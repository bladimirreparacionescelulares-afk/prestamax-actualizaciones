package com.vitrinapos.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Cada cambio de datos es una operación. En un equipo solo o en el principal se aplica directo;
 * en un equipo conectado se envía al principal, que la aplica y avisa a todos.
 */
@Serializable
sealed class Op {
    @Serializable @SerialName("settings")
    data class SaveSettings(val values: Map<String, String>) : Op()

    /**
     * Regla única de qué ve cada tipo de negocio: apaga [feature] (un [Feature], p. ej. "TALLER") en un negocio de tipo [type] que
     * lo tenía encendido sin datos ni extra comprado ([extras]: los del plan; null = sin nube). Una sola vez y solo quien guarda
     * los datos (la nube o el equipo principal): ningún equipo la manda ni la pone en la cola (ver [TypeFit]).
     */
    @Serializable @SerialName("typeFit")
    data class FitModulesToType(val feature: String, val type: String, val extras: List<String>? = null) : Op()

    @Serializable @SerialName("category")
    data class SaveCategory(val id: Long?, val name: String, val color: Long) : Op()

    /**
     * Borra una categoría (sus productos quedan sin categoría). [onlyIfEmpty]: la limpieza de repetidas (1.90): solo se
     * borra si al aplicarse sigue sin productos y hay otra con el mismo nombre (si no, no hace nada).
     */
    @Serializable @SerialName("categoryDel")
    data class DeleteCategory(val id: Long, val onlyIfEmpty: Boolean = false) : Op()

    /**
     * Crear o cambiar un producto. [was]: el producto como se veía al abrir su ficha (null al crearlo y en equipos de antes).
     * Con él solo se guarda lo que se cambió; lo que otro equipo cambió mientras tanto se queda (ver [EditMerge]).
     */
    @Serializable @SerialName("product")
    data class SaveProduct(val draft: ProductDraft, val user: String, val was: ProductDraft? = null) : Op()

    /** Asigna un código interno a los productos que no tienen. Devuelve {id: código}. */
    @Serializable @SerialName("ensureCodes")
    data class EnsureCodes(val ids: List<Long>) : Op()

    /**
     * "No conozco este código" (Vender): le pone a un producto el código que se escaneó (ver [CodeLink]). Sin código de barras
     * queda como su código; si ya tenía uno, se agrega como otro código (los dos sirven). Devuelve "main", "extra" o "same".
     * Con [packName] y [packQty] (la funda de 100) el código va en esa presentación: al escanearlo se vende la funda.
     * Devuelve "pack" (o "same" si ya lo tenía).
     */
    @Serializable @SerialName("productCode")
    data class AddProductCode(val productId: Long, val code: String, val user: String = "", val packName: String = "", val packQty: Double = 0.0) : Op()

    /**
     * Borra un producto. [unusedOnly] (Escanear y crear, al quitar uno recién creado): solo si no se ha usado (ventas,
     * compras, cotizaciones…; ver Repository.productUse); lo que entró al crearlo sale con un ajuste en el kardex.
     */
    @Serializable @SerialName("productDel")
    data class DeleteProduct(val id: Long, val unusedOnly: Boolean = false, val user: String = "") : Op()

    /** Cambia el ITBIS de varios productos a la vez: exento ([taxable] = false) o la tasa [rate] (18 o 16). Las ventas ya hechas no cambian. */
    /** Poner precios: el precio de venta de varios productos a la vez (los que se cargaron de una plantilla o están en 0). */
    @Serializable @SerialName("productsPrice")
    data class SetProductPrices(val prices: List<PriceChange>, val user: String = "") : Op()

    /** Catálogo listo: la foto de la lista a los productos que se pasaron. Solo a los que no tienen foto (no cambia la del dueño). */
    @Serializable @SerialName("productsPhoto")
    data class SetProductPhotos(val photos: List<ProductPhoto>, val user: String = "") : Op()

    @Serializable @SerialName("productsTax")
    data class SetProductsTax(val ids: List<Long>, val taxable: Boolean, val rate: Double?, val user: String = "") : Op()

    /**
     * Poner descuento a varios productos a la vez (72): [pct] por ciento (0 = quitar el descuento) hasta [until]
     * ("2026-12-31"; vacío = sin fecha). Los que tienen oferta la pierden; los que quedarían debajo del costo no se tocan.
     */
    @Serializable @SerialName("productsDiscount")
    data class SetProductsDiscount(val ids: List<Long>, val pct: Int, val until: String = "", val user: String = "") : Op()

    /**
     * Poner precio por mayor a varios (85): [mode] = [Wholesale.GENERAL] (el % general), [Wholesale.FIXED] ([price] a todos)
     * o [Wholesale.NONE] (no se venden por mayor). [min] "Por mayor desde N unidades": null = no se toca, 0 = se quita.
     * Con precio fijo, los que quedarían debajo del costo no se tocan.
     */
    @Serializable @SerialName("productsWholesale")
    data class SetProductsWholesale(val ids: List<Long>, val mode: Int, val price: Long = 0, val min: Double? = null, val user: String = "") : Op()

    /** Reportes de súper (78): "No volver a pedir" ([noReorder] true) o volver a pedir varios productos (el pedido sugerido no los trae). */
    @Serializable @SerialName("productsNoReorder")
    data class SetProductsNoReorder(val ids: List<Long>, val noReorder: Boolean, val user: String = "") : Op()

    /**
     * Editar en hoja (18-B): lo que se cambió en muchos productos, todo junto (se guarda todo o nada). Las existencias se
     * guardan como ajuste con [reason] ("Conteo", "Mercancía dañada"…; en el kardex sale "Conteo (hoja)"). Si un producto
     * cambió en otra caja desde que se cargó la hoja (su [SheetChange.was]), no se guarda nada y se dice cuál; [offline]
     * (lo que esperó en la cola sin internet) se guarda igual, como un cambio normal del producto.
     */
    @Serializable @SerialName("productsSheet")
    data class EditProductsBatch(val items: List<SheetChange>, val reason: String = "", val user: String = "", val offline: Boolean = false) : Op()

    /**
     * Ajuste de existencias a [newStock]. [expected]: la existencia que se veía al ajustar (null en equipos viejos). Si viene,
     * se aplica la diferencia: lo que otras cajas vendieron mientras tanto (por ejemplo, con el ajuste esperando sin internet) no se borra.
     */
    @Serializable @SerialName("adjust")
    data class AdjustStock(val productId: Long, val newStock: Double, val note: String, val user: String, val expected: Double? = null) : Op()

    @Serializable @SerialName("entry")
    data class RegisterEntry(val lines: List<EntryLine>, val supplierName: String?, val note: String, val user: String) : Op()

    @Serializable @SerialName("client")
    data class SaveClient(
        val id: Long?, val name: String, val phone: String, val email: String,
        val docId: String, val address: String, val notes: String,
        /** Límite de crédito (null = no se cambia; 0 = sin crédito). */
        val creditLimit: Long? = null,
        /** Centro de masajes: notas de salud (null = no se cambian). */
        val healthNotes: String? = null,
        /** Cumpleaños "MM-DD" (null = no se cambia; "" = se borra). */
        val birthday: String? = null,
        /** Consentimiento firmado: respuestas del cuestionario de salud (null = no se cambia) y cuándo se firmó. */
        val consentNotes: String? = null,
        val consentAt: Long? = null,
        /** Venta al por mayor (85): "Cliente por mayor" (null = no se cambia). */
        val wholesale: Boolean? = null,
        /** WhatsApp automático (89): "Acepta recibir avisos por WhatsApp" (null = no se cambia; se manda solo si cambió). */
        val waOptIn: Boolean? = null,
        /** El cliente como se veía al abrir su ficha (null en equipos de antes): solo se guarda lo que se cambió ([EditMerge]). */
        val was: ClientWas? = null,
    ) : Op()

    @Serializable @SerialName("clientDel")
    data class DeleteClient(val id: Long) : Op()

    /**
     * Archivar un cliente (o recuperarlo): no sale en Clientes, al elegir cliente en Vender ni en las búsquedas; sus ventas
     * siguen con su nombre. No se archiva con saldo a favor ni con ventas a crédito pendientes.
     */
    @Serializable @SerialName("clientArchive")
    data class SetClientArchived(val id: Long, val archived: Boolean) : Op()

    @Serializable @SerialName("supplier")
    data class SaveSupplier(
        val id: Long?, val name: String, val contact: String, val phone: String, val email: String,
        val docId: String, val address: String, val notes: String,
    ) : Op()

    @Serializable @SerialName("supplierDel")
    data class DeleteSupplier(val id: Long) : Op()

    @Serializable @SerialName("sale")
    data class RecordSale(
        val lines: List<CartLine>,
        val clientId: Long?,
        val clientName: String,
        val discount: Long,
        val paymentMethod: String,
        val received: Long,
        val quoteId: Long?,
        val deviceId: String,
        val userId: Long?,
        val userName: String,
        val createdAt: Long,
        /** Comprobante que pidió el cliente (tipo, RNC y nombre). */
        val fiscal: FiscalChoice? = null,
        /** e-CF ya firmado en una caja sin conexión. */
        val ecf: com.vitrinapos.fiscal.EcfIssued? = null,
        /** Venta hecha sin conexión: el principal la acepta aunque falte stock (queda anotado). */
        val offline: Boolean = false,
        /** Quien vende tiene permiso de vender sin existencias. */
        val allowNoStock: Boolean = false,
        /** Venta a crédito: cuándo vence. [received] es el abono inicial, pagado con [downMethod]. */
        val dueAt: Long? = null,
        val downMethod: String = "",
        /** Centro de masajes: los paquetes de esta venta son un regalo para este cliente, de parte de [giftFrom]. */
        val giftClientId: Long? = null,
        val giftFrom: String = "",
        /** Tarjetas de regalo de monto con que se paga parte (o todo) de esta venta. */
        val giftPays: List<GiftPay> = emptyList(),
        /** Lavadero: el turno que se cobra con esta venta. */
        val washTicketId: Long? = null,
        /** Lavadero: la venta (o renovación) de una membresía o paquete de lavados. */
        val washPlan: WashPlanSale? = null,
        /** Depósitos pagados en línea (cobros aprobados) que se descuentan de esta venta. */
        val prepaid: List<Long> = emptyList(),
        /** Farmacia: la parte que cubre el seguro (ARS) con su autorización; el cliente paga el resto. */
        val insurance: SaleInsurance? = null,
        /** Farmacia: la receta de los medicamentos controlados de la venta (1.74). */
        val rx: ControlledRx? = null,
        /**
         * Venta sin conexión: la tasa de ITBIS y si los precios lo incluyen, como estaban en el equipo al cobrar. La nube
         * calcula los totales con eso (lo que se cobró y se imprimió), no con su configuración de ahora. Null en equipos viejos.
         */
        val taxRate: Double? = null,
        val pricesIncludeTax: Boolean? = null,
        /**
         * Pago combinado (Caja y bancos): cada forma con su monto (la suma es lo que falta después de regalo, depósitos y seguro).
         * Vacío en equipos viejos y en cobros de una sola forma sin cuenta elegida: se usa [paymentMethod] y [received] como siempre.
         */
        val pays: List<PayPart> = emptyList(),
        /** Vender y cobrar en caja: el pedido que se cobra con esta venta (la venta queda a nombre de quien lo preparó). */
        val orderId: Long? = null,
        /** Vender y cobrar en caja: el administrador que puso su PIN para cambiar precios del pedido (regla "Con PIN"). */
        val priceAuthBy: String = "",
        /** Saldo a favor: lo que se paga con el saldo del cliente (no entra a la caja). 0 = no se usa. */
        val creditPay: Long = 0,
        /** Saldo a favor: el cambio del efectivo queda como saldo del cliente (entra a la caja, no sale como vuelto). */
        val keepChange: Boolean = false,
        /** Envases retornables (74): los depósitos que se cobran y los envases que trajo el cliente (no son venta: ver [Envases]). */
        val envases: List<EnvaseQty> = emptyList(),
        /** Puntos para clientes (75): los puntos que usa el cliente para pagar y lo que valen (centavos; no entra a la caja). */
        val pointsUsed: Long = 0,
        val pointsPay: Long = 0,
        /**
         * Venta al por mayor (85): toda la venta va a precio por mayor (cliente por mayor o el botón "Por mayor"). Cada línea
         * dice si fue por mayor ([CartLine.wholesale]); una línea que llega a "Por mayor desde N" baja sola sin esto.
         */
        val wholesale: Boolean = false,
        /** Quién dejó vender por mayor: [Wholesale.BY_CLIENT] (el cliente por mayor), el encargado que puso su PIN, o vacío (su permiso). */
        val wholesaleBy: String = "",
    ) : Op()

    /**
     * Puntos para clientes (74): ajuste a mano de los puntos de un cliente (+ o -), con su motivo. Nunca deja el saldo por
     * debajo de cero. Devuelve el id del movimiento.
     */
    @Serializable @SerialName("pointsAdjust")
    data class AdjustPoints(val clientId: Long, val points: Long, val note: String, val user: String = "", val deviceId: String = "", val at: Long? = null) : Op()

    /**
     * Vender y cobrar en caja: el vendedor envía su carrito a la caja. Devuelve el id del pedido. [uid] es único: si llega
     * dos veces (la cola sin internet, o la caja lo creó desde el QR del papelito) se devuelve el mismo pedido.
     * [number] viene puesto cuando se creó sin conexión ("P-K7-03") o desde el QR; si no, lo pone la nube o el principal.
     */
    @Serializable @SerialName("orderCreate")
    data class CreateOrder(
        val uid: String, val lines: List<CartLine>, val clientId: Long?, val clientName: String, val clientDoc: String = "",
        val note: String = "", val ecfType: Int = 0, val quoteId: Long? = null,
        val sellerId: Long? = null, val sellerName: String = "", val deviceId: String = "", val createdAt: Long = 0,
        val number: String = "",
        /** "qr": la caja lo creó escaneando el papelito (sin internet en el equipo del vendedor). */
        val source: String = "",
        /** Quien lo prepara tiene permiso de vender sin existencias. */
        val allowNoStock: Boolean = false,
        /** Descuento del pedido (el de la cotización o el que dio el vendedor con su permiso); la caja lo cobra igual. */
        val discount: Long = 0,
        /**
         * El nombre para llamar al cliente ("Juan Méndez"): lo dice en la caja junto con su número y sale en la TV.
         * Vacío (equipos viejos): se usa el nombre del cliente si no es consumidor final.
         */
        val callName: String = "",
    ) : Op()

    /** Anula un pedido que no se ha cobrado (libera lo apartado). */
    @Serializable @SerialName("orderVoid")
    data class VoidOrder(val id: Long, val reason: String = "", val user: String = "") : Op()

    /** Despacho: el pedido pagado se entregó al cliente. */
    @Serializable @SerialName("orderDeliver")
    data class DeliverOrder(val id: Long, val user: String = "") : Op()

    /** La caja llama el pedido en la TV ("Pase a caja"). [station]: el nombre de la caja que llama. */
    @Serializable @SerialName("orderCall")
    data class CallOrder(val id: Long, val station: String = "", val user: String = "") : Op()

    /** Vencen los pedidos abiertos cuya hora de vencer es antes de [before] (los anula y libera lo apartado). Lo hace la nube o el principal. */
    @Serializable @SerialName("orderExpire")
    data class ExpireOrders(val before: Long) : Op()

    /**
     * El equipo se anota en "¿Qué hace cada equipo?" (Configuración → Cobrar en caja) la primera vez que se abre con el
     * modo encendido, con su papel de fábrica. Es una operación del equipo, no un cambio de configuración: la puede hacer
     * cualquier usuario activo. Solo agrega el equipo si no está en la lista; nunca cambia el papel de otro (ni el suyo,
     * si ya estaba). Devuelve true si lo agregó.
     */
    @Serializable @SerialName("orderStation")
    data class RegisterStation(val station: OrderStation) : Op()

    /** Lote de tarjetas de regalo: los códigos vienen hechos (así son los mismos en todos los equipos). Devuelve su id. */
    @Serializable @SerialName("giftBatch")
    data class CreateGiftBatch(
        val name: String, val kind: String, val amount: Long, val productId: Long?, val price: Long, val sold: Boolean,
        val expiresAt: Long?, val template: String, val title: String, val message: String, val background: String?,
        val codes: List<String>, val user: String = "",
        /** Varios productos en una misma tarjeta (con su cantidad). Vacío: la tarjeta regala solo [productId]. */
        val items: List<GiftItem> = emptyList(),
    ) : Op()

    /** Cambia el nombre o el diseño de un lote (para volver a imprimir). */
    @Serializable @SerialName("giftBatchDesign")
    data class UpdateGiftBatch(val id: Long, val name: String, val template: String, val title: String, val message: String, val background: String?) : Op()

    /** Canjea una tarjeta de servicio o paquete: queda en la ficha del cliente como paquete. Devuelve el id del paquete (0 si no hay). */
    @Serializable @SerialName("giftRedeem")
    data class RedeemGiftCard(val code: String, val clientId: Long?, val user: String = "") : Op()

    /** Pausa, reanuda o cancela la membresía de un cliente. */
    @Serializable @SerialName("membershipStatus")
    data class SetMembership(val id: Long, val status: String, val note: String = "", val user: String = "") : Op()

    /** Anula una tarjeta (perdida o dañada) que todavía no se ha usado. */
    @Serializable @SerialName("giftVoid")
    data class VoidGiftCard(val code: String, val reason: String, val user: String = "") : Op()

    /** Entrada o salida de efectivo en la caja abierta de un equipo. */
    @Serializable @SerialName("cashMove")
    data class CashMove(val deviceId: String, val kind: String, val amount: Long, val note: String, val user: String,
        /** Gasto con su comprobante de gasto menor (E43). */
        val ecf43: Boolean = false,
        /** Contabilidad: categoría del gasto. */
        val category: String = "",
        /** Cuándo se hizo en el equipo. */
        val at: Long? = null) : Op()

    /**
     * Conteo de prueba (71): "Anotar conteo (sin cerrar)" guarda cuánto se contó en la caja abierta de un equipo a esa hora
     * (lo que debía haber lo pone quien la aplica). No mueve dinero y la caja sigue abierta.
     */
    @Serializable @SerialName("cashCount")
    data class CashCount(val deviceId: String, val counted: Long, val note: String = "", val user: String = "",
        /** Cuándo se contó en el equipo. */
        val at: Long? = null) : Op()

    /** Contabilidad: la categoría de un gasto ([source] "cash" = de la caja, "payable" = cuenta por pagar). */
    @Serializable @SerialName("expenseCategory")
    data class SetExpenseCategory(val source: String, val id: Long, val category: String) : Op()

    /**
     * Abono a ventas a crédito. Con [saleId] va a esa venta; si no, a las ventas pendientes del cliente, de la más vieja a la más nueva.
     * Devuelve el número del recibo.
     */
    @Serializable @SerialName("creditPayment")
    data class ReceiveCreditPayment(
        val clientId: Long?, val saleId: Long?, val amount: Long, val method: String, val note: String = "",
        val deviceId: String = "", val user: String = "",
        /**
         * Cobrado sin internet (el dinero ya se recibió): si al llegar ya se debe menos (otra caja cobró lo mismo), la nube
         * no lo rechaza; aplica lo que se debe y deja el resto anotado para devolverlo o tenerlo a favor del cliente.
         */
        val offline: Boolean = false,
        /** Abono por transferencia: la cuenta del negocio a donde llegó (null = la predeterminada). */
        val accountId: Long? = null,
    ) : Op()

    /** Centro de masajes: el cliente usa una sesión de su paquete. Devuelve el id del uso (para el ticket). */
    @Serializable @SerialName("sessionUse")
    data class UseSession(
        val packageId: Long, val therapist: String, val room: String, val note: String = "", val deviceId: String = "", val user: String = "",
        /** Propina para el terapeuta. */
        val tip: Long = 0,
    ) : Op()

    /** Cita del centro de masajes (nueva o cambiada). Devuelve su id. */
    @Serializable @SerialName("appointment")
    data class SaveAppointment(
        val id: Long?, val clientId: Long?, val clientName: String, val phone: String, val productId: Long?, val service: String,
        val packageId: Long?, val therapist: String, val room: String, val startAt: Long, val minutes: Int, val note: String = "", val user: String = "",
        /**
         * Masajes (95): los extras de la cita, con su precio y sus minutos de ese día ([minutes] ya los incluye). null = lo manda
         * un equipo de antes (no los conoce): la cita se queda con los que tenía. Un equipo nuevo siempre manda la lista.
         */
        val extras: List<ApptExtra>? = null,
    ) : Op()

    /**
     * Masajes (95): un extra de los servicios ("Piedras calientes", +RD$400, sin tiempo o con minutos extra) en los servicios
     * [services]. [id] lo pone el equipo (nuevo o el de uno que ya existe); [remove] lo quita. Devuelve su id.
     */
    @Serializable @SerialName("spaExtra")
    data class SaveSpaExtra(
        val id: Long, val name: String, val price: Long, val minutes: Int = 0, val services: List<Long> = emptyList(),
        val remove: Boolean = false, val user: String = "",
    ) : Op()

    /** Cambia el estado de una cita. Al terminarla con paquete, se usa la sesión (devuelve el id del uso, para el ticket). */
    @Serializable @SerialName("appointmentStatus")
    data class SetAppointmentStatus(val id: Long, val status: String, val deviceId: String = "", val user: String = "", val tip: Long = 0) : Op()

    /** Se le envió el recordatorio de la cita al cliente. */
    @Serializable @SerialName("appointmentReminded")
    data class MarkReminded(val id: Long) : Op()

    /**
     * Recordatorio de la cita por WhatsApp automático (93): lo que respondió el cliente con los botones. CONFIRM ("Sí, confirmo":
     * la cita queda Confirmada) y CHANGE ("Necesito cambiarla": el aviso amarillo de la agenda) los anota solo la nube al recibir
     * la respuesta, con [at] la hora en que respondió. CLEAR: el negocio quita el aviso (✕) desde cualquier equipo.
     */
    @Serializable @SerialName("appointmentWa")
    data class SetAppointmentWa(val id: Long, val kind: String, val at: Long = 0) : Op() {
        companion object {
            const val CONFIRM = "CONFIRM"
            const val CHANGE = "CHANGE"
            const val CLEAR = "CLEAR"
        }
    }

    /**
     * Masajes (92): bloquea unas horas de un terapeuta en la agenda ([startAt], [endAt]; todo el día = de 12 a 12). En ellas
     * no se le dan citas ni se ofrecen en la página de reservas. Devuelve su id.
     */
    @Serializable @SerialName("spaBlock")
    data class SaveSpaBlock(val therapist: String, val startAt: Long, val endAt: Long, val reason: String = "", val user: String = "") : Op()

    /** Masajes (92): quita unas horas bloqueadas (se tocan en la agenda). */
    @Serializable @SerialName("spaBlockRemove")
    data class RemoveSpaBlock(val id: Long, val user: String = "") : Op()

    /** Masajes (94): perdona las faltas ("No vino") de un cliente: esas citas ya no cuentan para la regla de Reservas en línea. */
    @Serializable @SerialName("spaForgive")
    data class ForgiveNoShows(val clientId: Long?, val ids: List<Long>, val user: String = "") : Op()

    /**
     * Masajes (96): la nota de la sesión de la cita [appointmentId] al terminarla: [zones] tocadas, [pressure] (ver
     * [SpaNotes.PRESSURES]), [oil] y "Cómo va / para la próxima" ([note]). Una por cita: guardarla otra vez la cambia. Devuelve su id.
     */
    @Serializable @SerialName("spaNote")
    data class SaveSpaNote(
        val appointmentId: Long, val zones: List<String> = emptyList(), val pressure: String = "", val oil: String = "", val note: String = "",
        val user: String = "",
    ) : Op()

    /** Anula el uso de una sesión: la sesión vuelve al paquete. */
    @Serializable @SerialName("sessionUseVoid")
    data class VoidSessionUse(val id: Long, val reason: String, val user: String = "") : Op()

    /** Anula un recibo de abono: el saldo vuelve a las ventas. */
    @Serializable @SerialName("creditPaymentVoid")
    data class VoidCreditPayment(val number: Long, val reason: String, val deviceId: String = "", val user: String = "") : Op()

    @Serializable @SerialName("saleVoid")
    data class VoidSale(val saleId: Long, val user: String, val reason: String = "", val deviceId: String = "") : Op()

    /** Reserva un bloque de números e-NCF del rango autorizado para que una caja pueda facturar sin conexión. */
    @Serializable @SerialName("fiscalBlock")
    data class ReserveFiscalBlock(val ecfType: Int, val deviceId: String, val size: Int) : Op()

    /** Registra un rango de e-NCF autorizado por la DGII. */
    @Serializable @SerialName("fiscalRange")
    data class SaveFiscalRange(val ecfType: Int, val fromNo: Long, val toNo: Long, val expiresAt: Long?) : Op()

    @Serializable @SerialName("fiscalRangeDelete")
    data class DeleteFiscalRange(val id: Long) : Op()

    /** Vuelve a emitir, con un e-NCF nuevo, el comprobante rechazado (o con error) de una venta, con los datos del cliente corregidos (2.7c). */
    @Serializable @SerialName("ecfReissue")
    data class ReissueEcf(val docId: Long, val ecfType: Int, val rnc: String, val name: String, val deviceId: String = "", val user: String = "") : Op()

    /** El equipo salió del negocio: los números e-NCF que tenía reservados y no usó se anulan ante la DGII (2.7c). */
    @Serializable @SerialName("fiscalRelease")
    data class ReleaseFiscalBlocks(val deviceId: String) : Op()

    /** Vuelve a mandar a la DGII una anulación de números que dio error (2.7c). */
    @Serializable @SerialName("ecfVoidRetry")
    data class RetryEcfVoid(val id: Long) : Op()

    /**
     * Aprueba o rechaza comercialmente una factura recibida de un suplidor (2.4b). La firma y la envía la nube.
     * Con [acceptUnverified]: no se responde nada al suplidor; el dueño acepta una factura que no se pudo confirmar con la
     * DGII ("Aceptar de todos modos") y entra a cuentas por pagar y al 606.
     */
    @Serializable @SerialName("ecfAnswer")
    data class AnswerReceivedEcf(val id: Long, val approve: Boolean, val reason: String, val user: String = "", val acceptUnverified: Boolean = false) : Op()

    @Serializable @SerialName("quote")
    data class SaveQuote(
        val id: Long?, val clientId: Long?, val clientName: String, val lines: List<CartLine>,
        val discount: Long, val validDays: Int, val notes: String, val status: String, val user: String,
        /** Venta al por mayor (86): cotización por mayor y quién lo dejó (como en [RecordSale]); las líneas dicen cuáles bajaron. */
        val wholesale: Boolean = false, val wholesaleBy: String = "",
    ) : Op()

    @Serializable @SerialName("quoteStatus")
    data class SetQuoteStatus(val id: Long, val status: String) : Op()

    @Serializable @SerialName("quoteDel")
    data class DeleteQuote(val id: Long) : Op()

    @Serializable @SerialName("cashOpen")
    data class OpenCash(val amount: Long, val deviceId: String, val user: String,
        /** Cuándo se abrió en el equipo (sin internet llega después): la caja cuenta las ventas desde esa hora. */
        val at: Long? = null) : Op()

    @Serializable @SerialName("cashClose")
    data class CloseCash(val sessionId: Long, val counted: Long, val notes: String, val authorizedBy: String = "", val user: String = "",
        /** Cuándo se cerró en el equipo. */
        val at: Long? = null) : Op()

    /** Recibe o edita un equipo. El abono (si hay) entra como cobro en Caja. */
    @Serializable @SerialName("repair")
    data class SaveRepair(
        val draft: RepairDraft,
        val depositMethod: String,
        val deviceId: String,
        val userId: Long?,
        val userName: String,
        /**
         * Abono con [PaymentMethods.IN_DRAWER] ("Ya está en la caja"): el día en que el cliente lo dejó (AAAA-MM-DD). Ese
         * dinero ya se contó al abrir la caja: entra a la orden y a Ventas, pero no se suma otra vez a la caja.
         */
        val depositLeftOn: String? = null,
    ) : Op()

    /**
     * Abono a una orden que ya está en el taller (no entregada). Entra como cobro igual que el abono al recibir; con
     * [PaymentMethods.IN_DRAWER], [leftOn] es el día en que el cliente lo dejó (AAAA-MM-DD). Devuelve el id de la venta.
     */
    @Serializable @SerialName("repairDeposit")
    data class AddRepairDeposit(
        val repairId: Long,
        val amount: Long,
        val method: String,
        val leftOn: String? = null,
        val deviceId: String = "",
        val userId: Long? = null,
        val userName: String = "",
    ) : Op()

    /** Nota de la orden (la ven en la orden, la venta de entrega y el reporte del taller). Se puede cambiar siempre; vacía la quita. */
    @Serializable @SerialName("repairNote")
    data class SetRepairNote(val id: Long, val note: String, val user: String = "") : Op()

    /**
     * Las fotos de la orden (73): se agregan o se quitan en cualquier momento, también después de entregar. [photos]: los
     * nombres separados por coma. No mueve la fecha de la orden ("listo hace 3 días" sigue igual).
     */
    @Serializable @SerialName("repairPhotos")
    data class SetRepairPhotos(val id: Long, val photos: String, val user: String = "") : Op()

    /** Diagnóstico del técnico (73): solo lo ve el taller. Vacío lo quita. No mueve la fecha de la orden. */
    @Serializable @SerialName("repairDiagnosis")
    data class SetRepairDiagnosis(val id: Long, val text: String, val user: String = "") : Op()

    /**
     * Presupuesto aprobado (73): por dónde lo aprobó el cliente ([RepairInfo.channels]) y cuándo ([at]; null = ahora).
     * [via] vacío quita la aprobación. No mueve la fecha de la orden.
     */
    @Serializable @SerialName("repairApproval")
    data class SetRepairApproval(val id: Long, val via: String, val at: Long? = null, val user: String = "") : Op()

    /**
     * Novedad al cliente: un mensaje corto del taller que el cliente ve en la página de su orden ("Mensaje del taller").
     * Queda en el historial de la orden ([RepairNews.EVENT], con quién lo mandó). [estimatedAt]: la entrega estimada nueva
     * (null = no se cambia), igual que al editar la orden. No cambia el estado.
     */
    @Serializable @SerialName("repairNews")
    data class SendRepairNews(val id: Long, val text: String, val estimatedAt: Long? = null, val user: String = "") : Op()

    @Serializable @SerialName("repairStatus")
    data class SetRepairStatus(val id: Long, val status: String, val note: String, val user: String) : Op()

    /** Entrega del equipo: cobra el saldo (repuestos y servicio menos el abono) y cierra la orden. */
    @Serializable @SerialName("repairDeliver")
    data class DeliverRepair(
        val id: Long,
        val lines: List<CartLine>,
        val repaired: Boolean,
        val paymentMethod: String,
        val received: Long,
        val note: String,
        val deviceId: String,
        val userId: Long?,
        val userName: String,
        /**
         * Entregado "Sin reparar": qué pasó con cada pieza que ya salió del inventario para la orden (vuelve o se dañó).
         * Las que no están aquí vuelven al inventario.
         */
        val fates: List<PartFate> = emptyList(),
        /**
         * Entregado sin internet (esperó en la cola): ya se cobró. Si al llegar la orden ya estaba entregada en otro equipo,
         * la venta queda (el dinero entró) sin mover el inventario otra vez y queda anotada "para revisar".
         */
        val offline: Boolean = false,
        /** El e-CF que firmó el equipo sin internet (la nube lo guarda con la venta en vez de firmar otro). */
        val ecf: com.vitrinapos.fiscal.EcfIssued? = null,
        /** Cuándo se entregó en el equipo (sin internet). */
        val at: Long? = null,
    ) : Op()

    /**
     * Cobrar juntos varios equipos del mismo cliente (85): una sola venta (un cobro, un ticket y una factura) con lo de cada
     * orden. Cada una se entrega como con [DeliverRepair] (reparado o sin reparar, su garantía, sus piezas y su abono) y
     * todas quedan con la misma venta. Todo o nada: si una no se puede entregar, no se entrega ninguna.
     */
    @Serializable @SerialName("repairsDeliver")
    data class DeliverRepairs(
        val orders: List<RepairHandoff>,
        val paymentMethod: String,
        val received: Long,
        val note: String,
        val deviceId: String,
        val userId: Long?,
        val userName: String,
        /** Entregado sin internet (ver [DeliverRepair.offline]). */
        val offline: Boolean = false,
        val ecf: com.vitrinapos.fiscal.EcfIssued? = null,
        val at: Long? = null,
    ) : Op()

    /**
     * Piezas y servicios de la orden (65): una pieza del inventario (sale del inventario al momento) o un servicio, con lo
     * que se le cobra al cliente. [free]: la pieza sale, pero no se cobra (garantía o regalo). [cost]: lo que costó (un
     * servicio con "Precio y costo al vender"); null = el costo del producto. Devuelve el id de la línea.
     */
    @Serializable @SerialName("repairLineAdd")
    data class AddRepairLine(
        val repairId: Long,
        val productId: Long,
        val qty: Double,
        val price: Long,
        val cost: Long? = null,
        val free: Boolean = false,
        val detail: String = "",
        val user: String = "",
    ) : Op()

    /** Quita una línea de la orden. Una pieza [back] vuelve al inventario (no se usó); si no, se dañó y va a mermas. */
    @Serializable @SerialName("repairLineDel")
    data class RemoveRepairLine(val id: Long, val back: Boolean = true, val user: String = "") : Op()

    /** Mano de obra de la orden. null = lo que queda del presupuesto después de las piezas y servicios. */
    @Serializable @SerialName("repairLabor")
    data class SetRepairLabor(val repairId: Long, val amount: Long?, val user: String = "") : Op()

    @Serializable @SerialName("userPermissions")
    data class SetUserPermissions(val id: Long, val permissions: String) : Op()

    // ---------- Inventario (1.9) ----------

    /** Compra a un proveedor: suma existencias, recalcula el costo promedio y guarda el NCF. */
    @Serializable @SerialName("purchase")
    data class SavePurchase(
        val supplierId: Long?, val supplierName: String, val supplierRnc: String, val ncf: String, val docDate: Long,
        val lines: List<PurchaseLine>, val tax: Long, val paymentMethod: String, val note: String, val user: String,
        /** Compra a crédito: cuándo vence (queda en cuentas por pagar). */
        val dueAt: Long? = null,
        /** Almacén o sucursal donde entra la mercancía (null = la de este equipo). */
        val branchId: Long? = null,
        /** El pedido por recibir de donde salió (63): al registrarla, el pedido se quita. */
        val orderId: Long? = null,
    ) : Op()

    /**
     * Pedido por recibir (63): "Convertir en compra" en el pedido sugerido guarda lo que se le pidió al proveedor, sin
     * tocar la existencia, para registrar la compra cuando llegue la mercancía. Con [id], lo cambia. Devuelve su id.
     */
    @Serializable @SerialName("purchaseOrder")
    data class SavePurchaseOrder(
        val id: Long?, val supplierId: Long?, val supplierName: String, val lines: List<OrderLine>, val note: String = "", val user: String = "",
    ) : Op()

    /** Quita un pedido por recibir (no llegó o ya no se quiere). */
    @Serializable @SerialName("purchaseOrderDelete")
    data class DeletePurchaseOrder(val id: Long, val user: String = "") : Op()

    /**
     * Recibir mercancía (74): "Guardar y seguir luego" guarda en el pedido [orderId] lo que se lleva recibido ([draft]); sin
     * pedido (recibir sin pedido) crea uno vacío con ese proveedor. [close]: quita el pedido (lo que faltó no se deja
     * pendiente). Devuelve el id del pedido.
     */
    @Serializable @SerialName("receiving")
    data class SaveReceiving(
        val orderId: Long?, val supplierId: Long?, val supplierName: String, val draft: ReceiveDraft? = null, val close: Boolean = false, val user: String = "",
    ) : Op()

    /**
     * Recibir mercancía (74), "Terminar": lo que llegó entra al inventario como una compra (con su NCF, a crédito o al
     * contado), se ponen los [prices] elegidos y el pedido queda solo con lo que faltó (o se quita si llegó todo). Devuelve
     * el id de la compra.
     */
    @Serializable @SerialName("receiveGoods")
    data class ReceiveGoods(
        val orderId: Long?, val supplierId: Long?, val supplierName: String, val supplierRnc: String = "", val ncf: String = "", val docDate: Long,
        val lines: List<ReceiveLine>, val tax: Long = 0, val paymentMethod: String = PaymentMethods.CREDIT, val dueAt: Long? = null,
        val prices: List<PriceChange> = emptyList(), val branchId: Long? = null, val user: String = "",
    ) : Op()

    /** Cuenta por pagar que se anota a mano: un gasto fijo (luz, alquiler…) u otra deuda. Devuelve su id. */
    @Serializable @SerialName("payable")
    data class SavePayable(
        val id: Long?, val kind: String, val supplierId: Long?, val supplierName: String, val concept: String, val docNumber: String,
        val amount: Long, val dueAt: Long?, val recurring: String, val note: String, val user: String = "",
        /** Áreas del negocio: el área del gasto (null = no se cambia; 0 = de todo el negocio). */
        val areaId: Long? = null,
    ) : Op()

    /**
     * Comprobante de compras (E41): compra o servicio a quien no da comprobante fiscal, con las retenciones de ITBIS e ISR.
     * Queda como cuenta por pagar por lo que se le paga al suplidor; con [payMethod] se paga en el momento. Devuelve el e-NCF.
     */
    @Serializable @SerialName("ecfPurchase")
    data class IssuePurchaseEcf(
        val supplierId: Long?, val name: String, val idNumber: String, val lines: List<PurchaseEcfLine>,
        val itbisRetPct: Int, val isrRetPct: Int, val payMethod: String, val deviceId: String = "", val user: String = "",
    ) : Op()

    /** Nota de débito (E33) sobre una venta facturada: un cargo adicional (intereses, un cargo olvidado). Devuelve el e-NCF. */
    @Serializable @SerialName("ecfDebitNote")
    data class IssueDebitNote(
        val saleId: Long, val concept: String, val amount: Long, val taxable: Boolean, val method: String,
        val deviceId: String = "", val user: String = "",
    ) : Op()

    /** Pago (o abono) a una cuenta por pagar. Si es en efectivo, sale de la caja abierta del equipo. Devuelve el id del pago. */
    @Serializable @SerialName("payablePay")
    data class PayPayable(
        val payableId: Long, val amount: Long, val method: String, val note: String, val deviceId: String = "", val user: String = "",
        /** Pagado sin internet (el dinero ya salió): si al llegar ya se debe menos, se aplica lo que se debe y el resto queda anotado. */
        val offline: Boolean = false,
        /** Caja y bancos (Fase 2): el banco de donde salió (null = de la caja si es efectivo, o por fuera como antes). */
        val bank: PayFrom? = null,
    ) : Op()

    /** Anula un pago: el saldo vuelve a la cuenta (y el efectivo, a la caja). */
    @Serializable @SerialName("payablePayVoid")
    data class VoidPayablePayment(val id: Long, val reason: String, val deviceId: String = "", val user: String = "") : Op()

    /** Anula una cuenta por pagar que no tiene pagos. */
    @Serializable @SerialName("payableVoid")
    data class VoidPayable(val id: Long, val reason: String, val user: String = "") : Op()

    @Serializable @SerialName("purchaseVoid")
    data class VoidPurchase(val id: Long, val reason: String, val user: String) : Op()

    /**
     * Enviar productos a la báscula de etiquetas (62): anota lo que se mandó de cada producto (número, nombre, precio por
     * libra y días) para saber después qué cambió. A los que no tenían número de báscula se les pone el que va en el archivo.
     * [replace]: fue "Reemplazar todo en la báscula": lo anotado de los que no fueron se quita (la báscula ya no los tiene).
     * Un principal viejo no lo conoce y solo anota lo enviado.
     */
    @Serializable @SerialName("scaleSent")
    data class MarkScaleSent(val items: List<ScaleSentItem>, val user: String = "", val replace: Boolean = false) : Op()

    /**
     * "Traer de la báscula": crea como productos por peso los que la báscula tiene y Vitrina no (por su número), pone el
     * precio de la báscula en los que el dueño confirmó y anota lo que tiene la báscula. Devuelve {created, prices}.
     */
    @Serializable @SerialName("scaleImport")
    data class ImportScaleItems(val items: List<ScaleImportItem>, val user: String = "") : Op()

    /**
     * "Ponerles número" al terminar de importar: el número de báscula de varios productos por peso a la vez (todo o nada),
     * con las reglas de su ficha (1 a 9999, sin repetir el de otro producto). No anota nada como enviado a la báscula.
     */
    @Serializable @SerialName("scaleCodes")
    data class SetScaleCodes(val items: List<ScaleCodeItem>, val user: String = "") : Op()

    /**
     * Entrar mercancía desde la factura del suplidor (61): de una vez, el suplidor (si no estaba, se crea con el RNC de la
     * factura), los productos nuevos, los precios nuevos, lo que se recuerda de cada artículo y la compra con el e-NCF de la
     * factura (para el 606), a contado o a crédito (Por pagar). La factura queda unida a la compra: entra una sola vez.
     * Devuelve el id de la compra.
     */
    @Serializable @SerialName("ecfGoods")
    data class EnterEcfGoods(
        val ecfId: Long, val lines: List<EcfGoodsLine>, val paymentMethod: String, val dueAt: Long? = null,
        val user: String = "", val branchId: Long? = null,
    ) : Op()

    /** "Deshacer" el mismo día una mercancía que entró desde la factura: se anula su compra y la factura queda sin entrar. */
    @Serializable @SerialName("ecfGoodsUndo")
    data class UndoEcfGoods(val ecfId: Long, val user: String = "") : Op()

    /** "Es un gasto, no mercancía": la factura recibida cuenta como gasto con su categoría ([undo] = vuelve a sin entrar). */
    @Serializable @SerialName("ecfExpense")
    data class MarkEcfExpense(val ecfId: Long, val category: String, val undo: Boolean = false, val user: String = "") : Op()

    /** Merma: mercancía dañada, vencida, perdida o de uso interno. */
    @Serializable @SerialName("stockLoss")
    data class StockLoss(val productId: Long, val qty: Double, val reason: String, val note: String, val serials: List<String>, val user: String, val authorizedBy: String = "") : Op()

    /**
     * Carnicería (66): despiezar [weight] (en la unidad de la pieza, kilos) de una pieza (cerdo entero, cuarto de res…) en
     * sus cortes. Sale la pieza, entra cada corte con el costo que le toca según lo que vale (ver [Butcher.plan]) y lo que no
     * se vende (hueso y grasa) queda como merma. Un corte con precio nuevo lo cambia. Devuelve el id del despiece.
     */
    @Serializable @SerialName("breakdown")
    data class BreakDown(val pieceId: Long, val weight: Double, val cuts: List<CutLine>, val user: String = "") : Op()

    /** Conteo físico: ajusta cada producto contado a lo que se contó (descontando lo vendido mientras se contaba). */
    @Serializable @SerialName("count")
    data class ApplyCount(val lines: List<CountLine>, val note: String, val user: String) : Op()

    /** Saldo a favor: "Dar saldo" a un cliente (un regalo, una compensación…), sin dinero de por medio. Devuelve el id del movimiento. */
    @Serializable @SerialName("clientCreditGive")
    data class GiveClientCredit(val clientId: Long, val amount: Long, val note: String, val user: String = "", val deviceId: String = "", val at: Long? = null) : Op()

    /**
     * Saldo a favor: "Quitar saldo" (se puso por error, se le devolvió por fuera, venció…). No sale dinero de la caja; el
     * motivo es obligatorio y nunca se quita más de lo que tiene. Devuelve el id del movimiento.
     */
    @Serializable @SerialName("clientCreditRemove")
    data class RemoveClientCredit(val clientId: Long, val amount: Long, val note: String, val user: String = "", val deviceId: String = "", val at: Long? = null) : Op()

    /**
     * Saldo a favor: "Devolver en efectivo" (hasta lo que tiene). Sale de la caja abierta de este equipo como un retiro y
     * se ve en el cierre como "Saldo a favor devuelto". Devuelve el id del movimiento.
     */
    @Serializable @SerialName("clientCreditCash")
    data class CashOutClientCredit(val clientId: Long, val amount: Long, val note: String = "", val deviceId: String = "", val user: String = "", val at: Long? = null) : Op()

    /** Devolución de una venta, total o parcial. */
    @Serializable @SerialName("saleReturn")
    data class ReturnSale(
        val saleId: Long, val lines: List<ReturnLine>, val reason: String, val refundMethod: String, val deviceId: String, val user: String,
        val authorizedBy: String = "",
        /** Reembolso repartido (venta con pago combinado): cada forma con su monto. Vacío = todo con [refundMethod]. */
        val refunds: List<PayPart> = emptyList(),
    ) : Op()

    /**
     * Cambiar por otro producto (84): lo que queda en un vale de cambio sale sin usarlo en una venta: devuelto en efectivo
     * de la caja abierta de este equipo ([ChangeVouchers.LEFT_CASH], como una devolución) o al saldo a favor del cliente
     * ([ChangeVouchers.LEFT_SALDO]). [amount] null = todo lo que le queda; [saleId]: la venta del cambio donde sobró.
     * Devuelve el id del uso del vale.
     */
    @Serializable @SerialName("changeVoucherOut")
    data class ChangeVoucherOut(
        val code: String, val how: String, val amount: Long? = null, val clientId: Long? = null, val saleId: Long? = null,
        val note: String = "", val deviceId: String = "", val user: String = "", val at: Long? = null,
    ) : Op()

    // ---------- Caja y bancos (Fase 1) ----------

    /** Crea o cambia una cuenta del negocio (banco o tarjetas por depositar). Devuelve su id. */
    @Serializable @SerialName("bankAccount")
    data class SaveBankAccount(
        val id: Long?, val kind: String, val name: String, val accountType: String, val last4: String, val opening: Long,
        val active: Boolean, val isDefault: Boolean, val note: String = "", val user: String = "",
    ) : Op()

    /** Deposita efectivo de la caja abierta de un equipo en un banco (con su boleta). Devuelve el id del movimiento. */
    @Serializable @SerialName("bankDeposit")
    data class DepositCash(
        val deviceId: String, val accountId: Long, val amount: Long, val doc: String, val note: String = "", val user: String = "",
        /** Cuándo se hizo en el equipo. */
        val at: Long? = null,
    ) : Op()

    /** Pasa dinero de una cuenta a otra (por ejemplo, de "Tarjetas por depositar" al banco). Devuelve el id del movimiento de entrada. */
    @Serializable @SerialName("bankMoveMoney")
    data class MoveMoney(val fromId: Long, val toId: Long, val amount: Long, val note: String = "", val user: String = "", val at: Long? = null) : Op()

    /**
     * Revisión de una transferencia: llegó ([Banks.CONFIRMED]), no llegó ([Banks.MISSING]) o, si no llegó y era a consumidor
     * final, se resolvió a mano ([Banks.RESOLVED]).
     */
    @Serializable @SerialName("bankCheck")
    data class CheckTransfer(val moveId: Long, val status: String, val note: String = "", val deviceId: String = "", val user: String = "", val at: Long? = null) : Op()

    // ---------- Caja y bancos (Fase 2) ----------

    /**
     * Un gasto que se pagó desde un banco, o con [income] una entrada que no es venta (intereses, un depósito de otro).
     * [at] es la fecha del banco (puede ser de días atrás, al cuadrar). Devuelve el id del movimiento.
     */
    @Serializable @SerialName("bankEntry")
    data class BankEntry(
        val accountId: Long, val amount: Long, val note: String, val category: String = "", val method: String = Banks.FORM_TRANSFER,
        val ref: String = "", val income: Boolean = false, val user: String = "", val at: Long? = null,
    ) : Op()

    /** Saca efectivo de un banco para la caja abierta de un equipo (entra a la caja y cuenta en el cierre). Devuelve el id del movimiento del banco. */
    @Serializable @SerialName("bankToCash")
    data class CashFromBank(
        val accountId: Long, val amount: Long, val deviceId: String, val note: String = "", val ref: String = "", val user: String = "", val at: Long? = null,
    ) : Op()

    /**
     * Llegó el depósito de las tarjetas: los cobros [moveIds] de "Tarjetas por depositar" (suman [gross]) salen; al banco
     * entra [net] y la comisión, su ITBIS y la retención quedan como gasto. Devuelve el id del depósito.
     */
    @Serializable @SerialName("cardSettle")
    data class SettleCards(
        val cardsId: Long, val bankId: Long, val moveIds: List<Long>, val gross: Long, val feePct: Double, val fee: Long, val feeTax: Long,
        val retention: Long, val net: Long, val processor: String = "", val doc: String = "", val user: String = "", val at: Long? = null,
    ) : Op()

    /**
     * Termina el cuadre de un banco con su estado de cuenta: guarda el cuadre (saldo del banco, diferencias y las filas) y
     * confirma las transferencias que salieron en el estado de cuenta. Devuelve el id del cuadre.
     */
    @Serializable @SerialName("bankRecon")
    data class FinishRecon(
        val accountId: Long, val fromAt: Long, val toAt: Long, val bankBalance: Long, val appBalance: Long, val matched: List<Long>,
        val rows: List<ReconRow>, val fileName: String = "", val user: String = "", val deviceId: String = "",
    ) : Op()

    /** Lavadero: un turno nuevo (la nube le da su número del día y su código) o cambiar sus datos. Devuelve su id. */
    @Serializable @SerialName("washTicket")
    data class SaveWashTicket(
        val id: Long?, val plate: String, val vehicleType: String, val color: String, val model: String,
        val clientId: Long?, val clientName: String, val phone: String, val items: List<WashItem>, val note: String = "",
        val bay: Int = 0, val washer: String = "", val reservation: String = "", val user: String = "",
        /** Usar los sellos: el lavado más caro del turno sale gratis (se revisa que la placa los tenga). */
        val reward: Boolean = false,
        /** Usar la membresía de este socio: los servicios que cubre salen en 0 y se le descuenta un lavado. */
        val memberId: Long? = null,
    ) : Op()

    /** Lavadero: pasar el turno de etapa (lavando, detalles, listo, entregado o cancelado), con su bahía y lavador. */
    @Serializable @SerialName("washStatus")
    data class SetWashStatus(val id: Long, val status: String, val bay: Int = 0, val washer: String = "", val user: String = "") : Op()

    /** Lavadero: las fotos del vehículo al recibirlo (rayones, golpes), separadas por coma. */
    @Serializable @SerialName("washPhotos")
    data class SetWashPhotos(val id: Long, val photos: String, val user: String = "") : Op()

    /** Lavadero: cancelar la membresía de un socio (ya no se puede usar ni renovar; lo pagado no se devuelve aquí). */
    @Serializable @SerialName("washMemberCancel")
    data class CancelWashMember(val id: Long, val user: String = "") : Op()

    /** Lavadero: cambiar las placas de un socio. */
    @Serializable @SerialName("washMemberPlates")
    data class SetWashMemberPlates(val id: Long, val plates: List<String>, val user: String = "") : Op()

    /** Lavadero: el carnet del socio (le da código y clave si todavía no tiene). Devuelve "código|clave". */
    @Serializable @SerialName("washMemberCard")
    data class WashMemberCard(val id: Long, val user: String = "") : Op()

    /** Lavadero: se le avisó al socio por WhatsApp que su membresía vence (para no repetirlo el mismo día). */
    @Serializable @SerialName("washMemberReminded")
    data class MarkWashReminded(val id: Long, val user: String = "") : Op()

    /** Lavadero: la propina del turno (para su lavador). */
    @Serializable @SerialName("washTip")
    data class SetWashTip(val id: Long, val tip: Long, val user: String = "") : Op()

    /**
     * Reserva en línea (página pública) o del mostrador, del lavadero o de masajes. Los precios, la hora libre y los límites
     * se revisan al guardarla (no se confía en lo que mande la página). Devuelve su id.
     */
    @Serializable @SerialName("booking")
    data class CreateBooking(
        val kind: String, val startAt: Long, val productIds: List<Long>, val clientName: String, val phone: String,
        val vehicleType: String = "", val plate: String = "", val therapist: String = "", val note: String = "",
        val source: String = BookingSource.WEB, val user: String = "",
        /** El cliente paga un depósito en línea (solo la página pública): la reserva espera el pago con su hora guardada. */
        val withDeposit: Boolean = false,
        /** Masajes (95): los extras del masaje que eligió el cliente ("¿Le agregas algo?"); suman precio y minutos. */
        val extras: List<Long> = emptyList(),
    ) : Op()

    // ---------- Cobros en línea (los anota la nube: un equipo no puede decir que algo se pagó) ----------

    /** Empieza un cobro con tarjeta (el cliente va a la página del banco). Devuelve su id. */
    @Serializable @SerialName("payStart")
    data class StartPayment(
        val kind: String, val provider: String, val env: String, val orderNumber: String, val bookingId: Long? = null, val memberId: Long? = null,
        val clientName: String = "", val phone: String = "", val concept: String = "", val amount: Long, val linkId: Long? = null,
        /** PayPal: lo que se cobra en dólares (centavos). */
        val usd: Long = 0,
        /** Renovación de una membresía que se cobra sola (tabla autoPay). */
        val autoPayId: Long? = null,
    ) : Op()

    /** Enlace de pago nuevo (lo crea la nube, que da el código). [detail]: renglones "nombre|monto" separados por saltos de línea. */
    @Serializable @SerialName("payLink")
    data class CreatePayLink(
        val code: String, val target: String, val clientId: Long? = null, val quoteId: Long? = null, val clientName: String, val phone: String,
        val concept: String, val detail: String = "", val amount: Long, val days: Int, val provider: String, val user: String = "",
        /** Fiados de equipos (88): "Pagar mi cuota" (target FIADO) va a las cuotas de este fiado. */
        val fiadoId: Long? = null,
    ) : Op()

    /** El negocio anula un enlace que no se ha pagado. */
    @Serializable @SerialName("payLinkCancel")
    data class CancelPayLink(val id: Long, val user: String = "") : Op()

    /** El cliente abrió el enlace (para saber si lo vio). */
    @Serializable @SerialName("payLinkOpen")
    data class PayLinkOpened(val id: Long) : Op()

    /** Lo que respondió el banco. Si es el depósito de una reserva, la reserva queda pagada (o sigue esperando otro intento). */
    @Serializable @SerialName("payResult")
    data class SetPaymentResult(val id: Long, val status: String, val authCode: String = "", val card: String = "", val message: String = "", val ref: String = "") : Op()

    /** Cobros que nadie terminó: se cierran y sus reservas sueltan la hora. */
    @Serializable @SerialName("payExpire")
    data class ExpirePayments(val before: Long) : Op()

    /** El negocio devolvió el dinero (en el portal del banco, o simulado en práctica). */
    @Serializable @SerialName("payRefund")
    data class RefundPayment(val id: Long, val note: String = "", val user: String = "") : Op()

    // ---------- Membresías que se cobran solas (Cobros 2 · Parte B) ----------

    /** Encender o apagar el cobro automático de una membresía que ya tiene la tarjeta guardada (desde la app; necesita internet). */
    @Serializable @SerialName("autoPayOn")
    data class SetAutoPay(val id: Long, val on: Boolean, val user: String = "") : Op()

    /** La nube prepara el enlace para que el cliente guarde su tarjeta ([kind]: WASH o SPA). Devuelve el id de su cobro automático. */
    @Serializable @SerialName("autoPayLink")
    data class AutoPayLink(val kind: String, val memberId: Long, val code: String, val days: Int = Payments.AUTO_LINK_DAYS, val user: String = "") : Op()

    /** El cliente guardó su tarjeta (lo anota la nube; la clave del banco queda cifrada aparte y nunca viaja). */
    @Serializable @SerialName("autoPayCard")
    data class AutoPayCard(val id: Long, val provider: String, val brand: String, val last4: String, val expires: String, val consentAt: Long) : Op()

    /** Se quitó la tarjeta guardada (la nube también la borra en el banco). */
    @Serializable @SerialName("autoPayRemove")
    data class AutoPayRemove(val id: Long, val user: String = "") : Op()

    /**
     * La nube aparta un intento de cobro (membresía + vencimiento + intento) y crea su cobro ANTES de hablar con el banco.
     * Si ese intento ya estaba apartado, no hace nada y devuelve null; si no, el id del intento.
     */
    @Serializable @SerialName("autoPayCharge")
    data class AutoPayCharge(
        val id: Long, val dueAt: Long, val attempt: Int, val orderNumber: String, val provider: String, val env: String, val amount: Long, val usd: Long = 0,
    ) : Op()

    /**
     * Lo que respondió el banco a un intento. [unsure] = no se sabe si se cobró (se pregunta antes de cualquier otro intento).
     * Aprobado: el cobro queda aprobado (la venta se registra con [AutoPayRenew]). Rechazado: se reintenta a los 2 y 4 días; al tercero se apaga.
     */
    @Serializable @SerialName("autoPayResult")
    data class AutoPayResult(
        val chargeId: Long, val status: String, val authCode: String = "", val card: String = "", val message: String = "", val ref: String = "",
        val unsure: Boolean = false,
    ) : Op()

    /**
     * Registra la renovación de un cobro en línea aprobado de una membresía: la misma venta que se hace en la caja con el plan
     * (con su comprobante si el negocio factura), pagada con ese cobro. Devuelve el id de la venta.
     */
    @Serializable @SerialName("autoPayRenew")
    data class AutoPayRenew(val paymentId: Long) : Op()

    /** La nube anota cómo va el cobro automático de una membresía (tarjeta vencida, falta registrar la venta…). */
    @Serializable @SerialName("autoPayState")
    data class AutoPayState(val id: Long, val state: String, val reason: String = "", val active: Boolean? = null) : Op()

    /** Confirmar, cancelar o marcar que no vino. [by]: quién la canceló ("Cliente" desde su enlace). */
    @Serializable @SerialName("bookingStatus")
    data class SetBookingStatus(val id: Long, val status: String, val by: String = "", val user: String = "") : Op()

    /** Cambiar la hora de una reserva (revisa que haya espacio). */
    @Serializable @SerialName("bookingMove")
    data class MoveBooking(val id: Long, val startAt: Long, val byClient: Boolean = false, val user: String = "") : Op()

    /** El cliente llegó: en el lavadero entra a la cola con su turno (devuelve el id del turno); en masajes, la cita pasa a "Llegó". */
    @Serializable @SerialName("bookingArrive")
    data class ArriveBooking(val id: Long, val user: String = "") : Op()

    /** Importa productos de un archivo (una parte: los archivos grandes van en varios envíos con el mismo [batch]). */
    @Serializable @SerialName("importProducts")
    data class ImportProducts(val batch: String, val fileName: String, val policy: String, val items: List<ImportItem>, val user: String = "") : Op()

    /** Deshace una importación (hasta 24 horas después). */
    @Serializable @SerialName("undoImport")
    data class UndoImport(val batch: String, val user: String = "") : Op()

    /** Une productos repetidos en uno: existencias, historial, IMEI y códigos. */
    @Serializable @SerialName("merge")
    data class MergeProducts(val keepId: Long, val mergeIds: List<Long>, val name: String) : Op()

    /** Anota en la actividad algo que pasó en el equipo (por ejemplo, ver la clave de un equipo del taller). */
    @Serializable @SerialName("log")
    data class LogEvent(val action: String, val detail: String) : Op()

    /** Registra los IMEI o números de serie de las unidades que ya están en existencia. */
    @Serializable @SerialName("units")
    data class AddUnits(val productId: Long, val serials: List<String>, val user: String) : Op()

    // ---------- Sucursales (2.2) ----------

    /** Crea o cambia una sucursal. */
    @Serializable @SerialName("branch")
    data class SaveBranch(
        val id: Long?, val name: String, val address: String, val phone: String, val active: Boolean,
        /** Almacén: solo guarda mercancía, no vende (null = no se cambia). */
        val warehouse: Boolean? = null,
    ) : Op()

    /** Mueve mercancía de un almacén o sucursal a otro, al momento (sin "en camino"). Devuelve el id del traslado. */
    @Serializable @SerialName("stockMove")
    data class MoveStock(val fromBranch: Long, val toBranch: Long, val lines: List<TransferLine>, val note: String, val user: String = "") : Op()

    // ---------- Áreas del negocio ----------

    /** Crea o cambia un área (nombre, color e ícono). Devuelve su id. */
    @Serializable @SerialName("area")
    data class SaveArea(val id: Long?, val name: String, val color: Long, val icon: String, val active: Boolean = true) : Op()

    /** Pone los productos en un área ([areaId] 0 o null = sin área). Devuelve cuántos cambiaron. */
    @Serializable @SerialName("productsArea")
    data class SetProductsArea(val ids: List<Long>, val areaId: Long?, val user: String = "") : Op()

    /** El área de una categoría entera: la categoría y todos sus productos pasan al área ([areaId] 0 o null = sin área). */
    @Serializable @SerialName("categoryArea")
    data class SetCategoryArea(val categoryId: Long, val areaId: Long?, val user: String = "") : Op()

    /** Las áreas que usa un equipo ("¿Qué área usa cada equipo?"): lo agrega a la lista o lo cambia. */
    @Serializable @SerialName("areaDevice")
    data class SetDeviceAreas(val device: AreaDevice) : Op()

    /**
     * El equipo se anota en "¿Qué área usa cada equipo?" la primera vez que se abre con las áreas encendidas (con todas las
     * áreas). Es una operación del equipo: la puede hacer cualquier usuario activo. Solo lo agrega si no está; nunca cambia
     * las áreas de uno que ya está. Devuelve true si lo agregó.
     */
    @Serializable @SerialName("areaDeviceJoin")
    data class RegisterAreaDevice(val device: AreaDevice) : Op()

    /** Las áreas que ve un empleado: ids separados por coma ("" = todas). */
    @Serializable @SerialName("userAreas")
    data class SetUserAreas(val id: Long, val areas: String) : Op()

    /** Sucursales donde trabaja un usuario: ids separados por coma ("" = todas). */
    @Serializable @SerialName("userBranches")
    data class SetUserBranches(val id: Long, val branches: String) : Op()

    /** Envía mercancía de la sucursal de este equipo a otra. */
    @Serializable @SerialName("transferSend")
    data class SendTransfer(val toBranch: Long, val lines: List<TransferLine>, val note: String, val user: String) : Op()

    /** Recibe una transferencia en la sucursal de destino. [received]: lo que llegó de cada artículo (vacío = todo). */
    @Serializable @SerialName("transferReceive")
    data class ReceiveTransfer(val id: Long, val received: Map<Long, Double>, val note: String, val user: String) : Op()

    /** Cancela una transferencia que todavía no se recibe: la mercancía vuelve a la sucursal de origen. */
    @Serializable @SerialName("transferCancel")
    data class CancelTransfer(val id: Long, val reason: String, val user: String) : Op()

    @Serializable @SerialName("user")
    data class SaveUser(val id: Long?, val name: String, val pinHash: String?, val role: String, val active: Boolean) : Op()

    /**
     * Desactivar un usuario (o reactivarlo): no entra en ningún equipo ni sale en las listas; su historial se queda.
     * [byId]: quien lo hace (lo pone el principal o la nube): nadie se desactiva a sí mismo.
     */
    @Serializable @SerialName("userActive")
    data class SetUserActive(val id: Long, val active: Boolean, val by: String = "", val byId: Long? = null) : Op()

    /** Eliminar un usuario que nunca hizo nada en Vitrina (sin ventas, ponches, cajas, actividad…). */
    @Serializable @SerialName("userDel")
    data class DeleteUser(val id: Long, val byId: Long? = null) : Op()

    /** Ponchar: entrada, almuerzo, vuelta o salida (con la hora del equipo, por si estaba sin internet). */
    @Serializable @SerialName("clock")
    data class ClockPunch(val userId: Long, val kind: String, val at: Long, val device: String = "") : Op()

    /** Corrige la asistencia de un día (olvidó ponchar): reemplaza lo de ese día. [inAt] null = no trabajó. */
    @Serializable @SerialName("clockFix")
    data class ClockFix(val userId: Long, val day: String, val inAt: Long?, val outAt: Long?, val lunchMin: Int, val reason: String, val by: String = "") : Op()

    /** Horario, ponchado obligatorio y comisión por ventas del empleado. */
    @Serializable @SerialName("userWork")
    data class SetUserWork(
        val id: Long, val schedule: String, val clockRequired: Boolean, val salesPct: Double,
        /** Salario fijo mensual y cada cuánto se paga. null = no se tocan (equipos de antes). */
        val salary: Long? = null, val payFreq: String? = null,
    ) : Op()

    /** Paga la nómina de un período: guarda las líneas, descuenta las cuotas de los avances y, si se pidió, saca el neto de la caja. */
    @Serializable @SerialName("payPayroll")
    data class PayPayroll(val from: Long, val to: Long, val lines: String, val fromCash: Boolean, val deviceId: String = "", val by: String = "",
        /** Caja y bancos (Fase 2): el neto sale de este banco. */
        val bank: PayFrom? = null) : Op()

    /** Bono o descuento de un empleado en la nómina de un período ([amount] 0 = quitarlo). */
    @Serializable @SerialName("payrollAdjust")
    data class SetPayrollAdjust(val userId: Long, val from: Long, val kind: String, val amount: Long, val note: String = "",
        /** Fin del período (la nómina semanal); null = la quincena que empieza en [from] (equipos de antes). */
        val to: Long? = null) : Op()

    /** Avance o préstamo a un empleado, en cuotas que se descuentan en la nómina. [loan]: préstamo (Recursos Humanos, 59). */
    @Serializable @SerialName("advance")
    data class GiveAdvance(val userId: Long, val amount: Long, val installments: Int, val note: String, val fromCash: Boolean, val deviceId: String = "", val by: String = "",
        val bank: PayFrom? = null, val loan: Boolean = false) : Op()

    /** Vacaciones de un empleado (días laborables). [voidId] = anular unas. */
    @Serializable @SerialName("vacation")
    data class SaveVacation(val userId: Long, val fromDay: String, val toDay: String, val days: Int, val note: String = "", val voidId: Long? = null) : Op()

    /** Comisión de la quincena pagada a un empleado. */
    @Serializable @SerialName("commissionPaid")
    data class MarkCommissionPaid(
        val userId: Long?, val name: String, val from: Long, val to: Long, val amount: Long, val note: String = "", val by: String = "",
        /** Sacar el pago de la caja de este equipo en la misma operación (así no sale dos veces si se reintenta). */
        val fromCash: Boolean = false, val deviceId: String = "",
        /** Caja y bancos (Fase 2): sale de este banco. */
        val bank: PayFrom? = null,
    ) : Op()

    /**
     * Pago a la TSS, al INFOTEP o a la DGII (IR-3) de lo que dejó la nómina de [period] ("2026-11"). Rebaja lo que se debe;
     * solo los recargos cuentan como gasto. [source]: CASH (sale de la caja de este equipo), BANK u OTHER.
     */
    @Serializable @SerialName("govPayment")
    data class PayGovernment(
        val period: String, val kind: String, val amount: Long, val surcharge: Long = 0, val ref: String = "", val source: String = "BANK",
        val paidAt: Long = 0, val deviceId: String = "", val by: String = "",
        /** Caja y bancos (Fase 2): el banco de donde salió (con [source] BANK). */
        val bank: PayFrom? = null,
    ) : Op()

    /** Anula un pago a la TSS o la DGII anotado por error (si salió de la caja, el efectivo vuelve a la caja). */
    @Serializable @SerialName("govPaymentVoid")
    data class VoidGovPayment(val id: Long, val deviceId: String = "", val by: String = "") : Op()

    /** Liquida a un empleado (prestaciones): guarda el detalle, descuenta sus avances, lo desactiva y, si se pidió, saca el neto de la caja. */
    /** Firma en pantalla del recibo de descargo: [who] EMPLOYEE o BUSINESS; [strokes] los trazos (ver [Signature]). */
    @Serializable @SerialName("severanceSign")
    data class SignSeverance(val id: Long, val who: String, val strokes: String, val signer: String = "", val by: String = "") : Op()

    @Serializable @SerialName("severance")
    data class PaySeverance(val userId: Long, val detail: String, val source: String = "CASH", val deviceId: String = "", val by: String = "",
        val bank: PayFrom? = null) : Op()

    /** Ficha del usuario como empleado (foto, contacto y datos básicos). Aparte de [SaveUser] para que los equipos viejos no la borren. */
    @Serializable @SerialName("userProfile")
    data class SetUserProfile(
        val id: Long, val photo: String = "", val phone: String = "", val cedula: String = "", val jobTitle: String = "", val hiredAt: Long = 0,
        val address: String = "", val emergencyName: String = "", val emergencyPhone: String = "", val notes: String = "",
    ) : Op()

    // ---------- Recursos Humanos (59) ----------

    /** Las operaciones de Recursos Humanos: las aplica [HrBook] y sus permisos están en [Hr]. */
    @Serializable
    sealed class HrOp : Op()

    /** Nuevo empleado o cambios en su ficha (también si usa el programa, su rol y su PIN). Devuelve su id. */
    @Serializable @SerialName("employee")
    data class SaveEmployee(
        val e: EmployeeDraft, val pinHash: String? = null, val by: String = "",
        /** Cambia la entrada al programa (usa el programa, rol o PIN): es de quien maneja Usuarios y permisos. Sin esto se dejan como están. */
        val access: Boolean = false,
    ) : HrOp()

    /**
     * Un permiso, una licencia o vacaciones. [request]: lo pide el empleado desde su sesión (queda "por aprobar");
     * si no, lo da quien maneja Recursos Humanos (queda aprobado). Devuelve su id.
     */
    @Serializable @SerialName("leave")
    data class SaveLeave(
        val userId: Long, val kind: String, val fromDay: String, val toDay: String, val days: Int, val halfDay: Boolean = false,
        val note: String = "", val request: Boolean = false, val by: String = "",
    ) : HrOp()

    /** Aprobar o negar un pedido de permiso o vacaciones. */
    @Serializable @SerialName("leaveDecide")
    data class DecideLeave(val id: Long, val approve: Boolean, val note: String = "", val by: String = "") : HrOp()

    /** Quitar un permiso o vacaciones (anotadas por error o que no tomó). */
    @Serializable @SerialName("leaveVoid")
    data class VoidLeave(val id: Long, val by: String = "") : HrOp()

    /** Aumento de salario desde el día [day] (aaaa-mm-dd), con su nota. Queda en el historial. */
    @Serializable @SerialName("raise")
    data class GiveRaise(val userId: Long, val salary: Long, val day: String, val note: String = "", val by: String = "") : HrOp()

    /**
     * El empleado paga (parte o todo) de un préstamo o avance antes de tiempo. El dinero entra a la caja de este equipo
     * ([toCash]), a un banco ([bank]) o por fuera.
     */
    @Serializable @SerialName("advanceRepay")
    data class RepayAdvance(val id: Long, val amount: Long, val toCash: Boolean = false, val bank: PayFrom? = null, val deviceId: String = "", val by: String = "") : HrOp()

    /** Horas extras anotadas a mano ([minutes]) un día; [voidId] = quitar unas. */
    @Serializable @SerialName("overtime")
    data class SaveOvertime(val userId: Long, val day: String, val minutes: Int, val note: String = "", val voidId: Long? = null, val by: String = "") : HrOp()

    /** Un documento del empleado (foto o PDF ya subido con su nombre de archivo); [voidId] = quitarlo. */
    @Serializable @SerialName("hrDoc")
    data class SaveHrDoc(val userId: Long, val kind: String, val name: String, val file: String, val voidId: Long? = null, val by: String = "") : HrOp()

    /** Se le envió su volante (por WhatsApp o correo): queda en el historial. */
    @Serializable @SerialName("payslipSent")
    data class MarkPayslipSent(val userId: Long, val from: Long, val to: Long, val via: String, val by: String = "") : HrOp()

    // ---------- Modo ponchador (60) ----------

    /**
     * Una marca hecha en un ponchador (sin nadie que haya entrado al programa): entrada o salida de [userId] a la hora del
     * ponchador ([at], por si estaba sin internet). [method]: PIN, QR (con el carnet [qr], que se vuelve a revisar) o ADMIN
     * (sin foto, con permiso de [allowedBy]). [photo]: la foto que tomó la cámara. [device]: el equipo (lo pone quien la
     * recibe); solo vale desde un equipo encendido como ponchador. Ver [Ponchador].
     */
    @Serializable @SerialName("kioskPunch")
    data class KioskPunch(
        val userId: Long, val kind: String, val at: Long, val method: String, val qr: String = "", val photo: String = "",
        val station: String = "", val device: String = "", val allowedBy: String = "",
    ) : Op()

    /** El PIN de ponchar de un empleado (4 números, distinto para cada uno; el equipo principal o la nube guarda su huella). */
    @Serializable @SerialName("punchPin")
    data class SetPunchPin(val userId: Long, val pin: String, val by: String = "") : HrOp()

    /** Carnet nuevo: sube la versión (el carnet viejo deja de servir). Devuelve lo que lleva el QR. */
    @Serializable @SerialName("carnet")
    data class PrintCarnet(val userId: Long, val by: String = "") : HrOp()

    /** "Anular esta marca" desde Revisar fotos (con el motivo): no cuenta para las horas ni la nómina. [undo]: deshacerlo. */
    @Serializable @SerialName("punchVoid")
    data class VoidPunch(val id: Long, val reason: String = "", val undo: Boolean = false, val by: String = "") : HrOp()

    /**
     * Encender o apagar un equipo como ponchador (con su nombre) y cómo se poncha en el negocio ([pinOn], [qrOn], [photo];
     * null = como estaba). [deviceId] lo pone quien la recibe: es el equipo que la manda.
     */
    @Serializable @SerialName("ponchador")
    data class SetPonchador(
        val deviceId: String, val name: String, val on: Boolean, val pinOn: Boolean? = null, val qrOn: Boolean? = null, val photo: Boolean? = null,
        val by: String = "",
    ) : HrOp()

    // ---------- Deudas sin venta (69) ----------

    /**
     * Las deudas sin venta (de antes, préstamos del negocio y personales): las aplica [Debts]. [personal]: si es de una deuda
     * personal (con su permiso); quien la aplica revisa que sea verdad.
     */
    @Serializable
    sealed class DebtOp : Op() {
        abstract val personal: Boolean
    }

    /**
     * Agregar una deuda ([kind]: [Debts.OLD], [Debts.LOAN] o [Debts.PERSONAL]) con su interés y su plan de pago. Un préstamo del
     * negocio sale de la caja ([source] CASH) o de un banco ([bank]). Devuelve su id.
     */
    @Serializable @SerialName("debtSave")
    data class SaveDebt(
        val kind: String, val clientId: Long?, val clientName: String, val clientPhone: String = "", val reason: String = "",
        val principal: Long, val rate: Double = 0.0, val rateMode: String = Debts.NONE,
        val plan: String = Debts.FREE, val count: Int = 1, val freq: String = Debts.MONTHLY, val firstDue: String = "", val installment: Long? = null,
        val sinceOn: String, val guarantee: String = "", val guaranteePhoto: String = "", val note: String = "",
        val source: String = "", val bank: PayFrom? = null, val deviceId: String = "", val user: String = "",
    ) : DebtOp() { override val personal: Boolean get() = kind == Debts.PERSONAL }

    /** Un abono (de la cuota más vieja a la más nueva). [method]: Efectivo/Tarjeta/Transferencia, o MANO/CUENTA/CAJA si es personal. Devuelve su id. */
    @Serializable @SerialName("debtPay")
    data class PayDebt(
        val debtId: Long, override val personal: Boolean, val amount: Long, val method: String, val accountId: Long? = null, val note: String = "",
        val deviceId: String = "", val user: String = "",
    ) : DebtOp()

    @Serializable @SerialName("debtPayVoid")
    data class VoidDebtPayment(val id: Long, override val personal: Boolean, val reason: String, val deviceId: String = "", val user: String = "") : DebtOp()

    /** Reprogramar lo que falta: cuotas nuevas (cuántas, cada cuánto y desde cuándo), una fecha o "Cuando pueda". */
    @Serializable @SerialName("debtReschedule")
    data class RescheduleDebt(
        val debtId: Long, override val personal: Boolean, val plan: String, val count: Int = 1, val freq: String = Debts.MONTHLY, val firstDue: String = "",
        val installment: Long? = null, val user: String = "",
    ) : DebtOp()

    /** "Perdonar lo que falta": la deuda se cierra (queda en el historial con el motivo). */
    @Serializable @SerialName("debtForgive")
    data class ForgiveDebt(val debtId: Long, override val personal: Boolean, val reason: String, val user: String = "") : DebtOp()

    /** Borrar una deuda sin abonos (la de un préstamo del negocio devuelve el dinero a la caja o al banco). */
    @Serializable @SerialName("debtDelete")
    data class DeleteDebt(val debtId: Long, override val personal: Boolean, val deviceId: String = "", val user: String = "") : DebtOp()

    /** La firma del acuerdo (trazos, ver [Signature]). */
    @Serializable @SerialName("debtSign")
    data class SignDebt(val debtId: Long, override val personal: Boolean, val strokes: String, val user: String = "") : DebtOp()

    /** "Ya lo saqué": sale de la caja el dinero del dueño apartado (no es gasto ni retiro del dueño). Devuelve el monto. */
    @Serializable @SerialName("ownerCashOut")
    data class TakeOwnerCash(val deviceId: String = "", val user: String = "") : DebtOp() { override val personal: Boolean get() = false }

    // ---------- Envases retornables (74) ----------

    /** Los envases retornables (cascos, botellas y huacales con depósito): los aplica [Envases]. */
    @Serializable
    sealed class EnvaseOp : Op()

    /** Un tipo de envase (nuevo o cambiado) con su depósito. Devuelve su id. */
    @Serializable @SerialName("envaseType")
    data class SaveEnvaseType(
        val id: Long?, val name: String, val emoji: String = "", val deposit: Long, val supplierId: Long? = null, val perCase: Int = 0,
        val active: Boolean = true, val user: String = "",
    ) : EnvaseOp()

    /** Qué envases lleva un producto (por unidad y por presentación). Reemplaza los que tenía; vacío = no lleva. */
    @Serializable @SerialName("envaseLinks")
    data class SetProductEnvases(val productId: Long, val links: List<EnvaseLinkIn>, val user: String = "") : EnvaseOp()

    /**
     * "Devolver envases" sin comprar: el cliente trae envases y se le da el depósito de la caja abierta del equipo (como una
     * devolución). Devuelve lo que salió de la caja.
     */
    @Serializable @SerialName("envaseReturn")
    data class ReturnEnvases(
        val items: List<EnvaseQty>, val clientId: Long? = null, val clientName: String = "", val deviceId: String = "", val user: String = "", val at: Long? = null,
    ) : EnvaseOp()

    /**
     * "Llegó el camión": los vacíos que se le dieron al proveedor y los llenos que trajo. La diferencia por el depósito va a
     * su cuenta por pagar (o queda a favor del negocio si se le dieron más). Devuelve el id de la cuenta por pagar (0 si no hubo).
     */
    @Serializable @SerialName("envaseTruck")
    data class EnvaseTruck(
        val envaseId: Long, val given: Int, val received: Int, val supplierId: Long?, val note: String = "", val deviceId: String = "", val user: String = "",
    ) : EnvaseOp()

    /** "Ajustar conteo": los vacíos o los que están en la calle, con el motivo (roto, perdido o conteo). [counted] es lo que hay. */
    @Serializable @SerialName("envaseAdjust")
    data class AdjustEnvases(
        val envaseId: Long, val target: String, val counted: Int, val reason: String, val note: String = "", val deviceId: String = "", val user: String = "",
    ) : EnvaseOp()
    // ---------- Promociones (77) ----------

    /** Las promociones de supermercado: las aplica [Promotions] (PromotionsRepo). Crear y editar productos. */
    @Serializable
    sealed class PromoOp : Op()

    /** Crear o cambiar una promoción ([PromoDraft.id] null = nueva). Devuelve su id. */
    @Serializable @SerialName("promoSave")
    data class SavePromo(val draft: PromoDraft, val user: String = "") : PromoOp()

    /** Pausar o seguir una promoción. */
    @Serializable @SerialName("promoPause")
    data class SetPromoPaused(val id: Long, val paused: Boolean, val user: String = "") : PromoOp()

    /** Borrar una promoción (las ventas que la usaron no cambian). */
    @Serializable @SerialName("promoDel")
    data class DeletePromo(val id: Long, val user: String = "") : PromoOp()

    // ---------- Recetas y producción (79) ----------

    /** Recetas y producción (panadería y comida preparada): las aplica [Recipes]. */
    @Serializable
    sealed class RecipeOp : Op()

    /**
     * La receta de un producto (reemplaza la que tenía). [mode] '' = Sin receta (se borra), [Recipes.BATCH] = se produce por
     * tandas que rinden [yieldQty], [Recipes.ON_SALE] = se prepara al venderlo (la receta es para 1). El costo del producto pasa
     * a ser el de la receta.
     */
    @Serializable @SerialName("recipe")
    data class SaveRecipe(
        val productId: Long, val mode: String, val yieldQty: Double = 1.0, val yieldUnit: String = "", val minutes: Int = 0,
        val lines: List<RecipeLineIn> = emptyList(), val extraName: String = "", val extraCost: Long = 0, val user: String = "",
    ) : RecipeOp()

    /** "Producir": [batches] tandas de un producto con receta: rebaja los ingredientes y entran las unidades. Devuelve el id. */
    @Serializable @SerialName("produce")
    data class Produce(
        val productId: Long, val batches: Double, val madeBy: String = "", val note: String = "", val deviceId: String = "", val user: String = "", val at: Long? = null,
    ) : RecipeOp()

    /** Anular una producción: los ingredientes vuelven y salen las unidades que entraron. */
    @Serializable @SerialName("produceVoid")
    data class VoidProduction(val id: Long, val reason: String = "", val user: String = "") : RecipeOp()

    // ---------- Pedidos a domicilio (80) ----------

    /** Pedidos a domicilio y el mensajero: los aplica [Delivery] (ver DeliveryRepo). [userId] y [user]: quien lo hizo (los pone quien la recibe). */
    @Serializable
    sealed class DeliveryOp : Op() {
        abstract val userId: Long?
        abstract val user: String
    }

    /** Un pedido nuevo (id null: devuelve su id) o cambiado mientras no ha salido. [weigh]: las líneas que se pesan al preparar. */
    @Serializable @SerialName("deliverySave")
    data class SaveDelivery(
        val id: Long?, val uid: String, val clientId: Long?, val clientName: String, val phone: String = "", val address: String,
        val reference: String = "", val mapLink: String = "", val zone: String = "", val lines: List<CartLine>, val weigh: List<Int> = emptyList(),
        val fee: Long = 0, val pay: String = DeliveryPay.CASH, val changeFor: Long = 0, val accountId: Long? = null, val payRef: String = "",
        val origin: String = DeliveryOrigin.WHATSAPP, val note: String = "", val courierId: Long? = null,
        override val userId: Long? = null, override val user: String = "", val deviceId: String = "", val at: Long? = null,
        /** Venta al por mayor (86): el pedido se tomó por mayor; al entregarlo, su venta queda como venta por mayor. */
        val wholesale: Boolean = false,
    ) : DeliveryOp()

    /** Al preparar: el peso de verdad de lo que se pesa (posición de la línea → cantidad). Cambia el total. */
    @Serializable @SerialName("deliveryWeigh")
    data class WeighDelivery(val id: Long, val weights: Map<Int, Double>, override val userId: Long? = null, override val user: String = "") : DeliveryOp()

    /**
     * Cambia el estado: PREPARANDO ("Empezar a preparar"), EN_CAMINO ("Salió", con [courierId]; el mensajero lo hace con
     * "Salir con este"), NUEVO (vuelve a salir después de que no lo recibieron) o ANULADO (con [reason]). Con el mismo estado y
     * otro [courierId], solo cambia el mensajero.
     */
    @Serializable @SerialName("deliveryMove")
    data class MoveDelivery(
        val id: Long, val status: String, val courierId: Long? = null, val reason: String = "",
        override val userId: Long? = null, override val user: String = "", val at: Long? = null,
    ) : DeliveryOp()

    /**
     * "Entregado y cobrado": cómo pagó ([method]: Efectivo, Tarjeta, Transferencia o Crédito), lo que le dieron ([received],
     * en efectivo), la aprobación y los últimos 4 de la tarjeta, el banco y la foto del comprobante de la transferencia. Se
     * registra la venta del pedido (con el envío aparte). Devuelve el id de la venta (0 en un equipo sin conexión).
     */
    @Serializable @SerialName("deliveryCharge")
    data class ChargeDelivery(
        val id: Long, val method: String, val received: Long = 0, val cardAuth: String = "", val cardLast4: String = "",
        val accountId: Long? = null, val payRef: String = "", val photo: String = "",
        override val userId: Long? = null, override val user: String = "", val deviceId: String = "", val at: Long? = null,
        /**
         * Vitrina Pedidos: el comprobante de la venta cuando el cliente pidió factura con RNC (crédito fiscal con su RNC y su
         * nombre, ya elegido al cobrar). null = consumo, como siempre. Solo vale con la facturación electrónica encendida.
         */
        val fiscal: FiscalChoice? = null,
    ) : DeliveryOp()

    /** "No lo recibió · devolver a la tienda": vuelve a la tienda con el motivo (no hubo venta: la existencia no se tocó). */
    @Serializable @SerialName("deliveryReturn")
    data class ReturnDelivery(val id: Long, val reason: String, override val userId: Long? = null, override val user: String = "", val at: Long? = null) : DeliveryOp()

    /**
     * "Recibir RD$…": el efectivo que el mensajero cobró entra a la caja abierta de este equipo (una entrada) y esos pedidos
     * quedan entregados en la caja. [amount] es lo que se vio en pantalla (debe ser lo que tiene). Devuelve el id.
     */
    @Serializable @SerialName("deliveryHandover")
    data class HandoverDelivery(
        val courierId: Long, val amount: Long, val ids: List<Long>, override val userId: Long? = null, override val user: String = "",
        val deviceId: String = "", val at: Long? = null,
    ) : DeliveryOp()

    /** La ubicación del mensajero mientras va en camino (cada minuto, solo si "Ver su ubicación en el mapa" está encendido). */
    @Serializable @SerialName("deliveryLocation")
    data class DeliveryLocation(val id: Long, val lat: Double, val lng: Double, val at: Long, override val userId: Long? = null, override val user: String = "") : DeliveryOp()

    /** Lo del mensajero en su ficha de usuario: lo que gana por envío (o por zona) y lo que puede hacer. */
    @Serializable @SerialName("courierSave")
    data class SaveCourier(
        val courierUserId: Long, val fee: Long, val byZone: Boolean = false, val canCard: Boolean = true, val canCredit: Boolean = false,
        val shareLocation: Boolean = false, override val userId: Long? = null, override val user: String = "",
    ) : DeliveryOp()

    // ---------- Vitrina Pedidos (81) ----------

    /** Vitrina Pedidos: el pedido que hace el cliente por el enlace del negocio y lo que hace la tienda con él (ver ShopRepo). */
    @Serializable
    sealed class ShopOp : Op() {
        abstract val user: String
    }

    /**
     * Un pedido de la página del negocio (lo aplica la nube; nunca lo manda un equipo). Los precios, las promociones y el
     * envío se calculan aquí otra vez (Shop.quote): la página solo dice qué y cuánto. [pay]: EFECTIVO, TARJETA o
     * TRANSFERENCIA (con [payPhoto]). Devuelve el id del pedido a domicilio.
     */
    @Serializable @SerialName("shopPlace")
    data class PlaceShopOrder(
        val code: String, val items: List<ShopItemReq>, val name: String, val phone: String, val address: String, val reference: String = "",
        val mapLink: String = "", val zone: String = "", val pay: String = Shop.PAY_CASH, val changeFor: Long = 0, val ifMissing: String = Shop.SWAP,
        val note: String = "", val rnc: String = "", val rncName: String = "", val payPhoto: String = "", val customerId: Long? = null,
        override val user: String = Shop.BY, val at: Long? = null,
        /** Fase 2 (82): el cliente pidió con su cuenta de Vitrina Pedidos y su correo está confirmado. */
        val verified: Boolean = false,
        /**
         * Fase 3 (83): [clientId] el cliente del negocio vinculado con su cuenta (para los puntos y el fiao); [points] los
         * puntos que aparta ("Usar mis puntos"); [paymentId] el cobro en línea ya aprobado de "Tarjeta ahora" (el pedido entra pagado).
         */
        val clientId: Long? = null,
        val points: Long = 0,
        val paymentId: Long? = null,
    ) : ShopOp()

    /** "Aceptar · 40–60 min": pasa a Preparando y el cliente lo ve en su enlace. */
    @Serializable @SerialName("shopAccept")
    data class AcceptShopOrder(val deliveryId: Long, val eta: String, override val user: String = "", val at: Long? = null) : ShopOp()

    /** "Rechazar…": el pedido se anula y el cliente ve el motivo. */
    @Serializable @SerialName("shopReject")
    data class RejectShopOrder(val deliveryId: Long, val reason: String, override val user: String = "", val at: Long? = null) : ShopOp()

    /**
     * "Bloquear este cliente" (o desbloquearlo): ese teléfono ya no puede pedir por la app. [customerId] (fase 2, 82): la
     * cuenta de Vitrina Pedidos del pedido; queda bloqueada también en este negocio (aunque pida con otro número).
     */
    @Serializable @SerialName("shopBlock")
    data class BlockShopPhone(
        val phone: String, val blocked: Boolean, val name: String = "", val reason: String = "", override val user: String = "", val customerId: Long? = null,
    ) : ShopOp()

    /** "En la app" de unos productos (sí o no). */
    @Serializable @SerialName("shopItems")
    data class SetShopItems(val productIds: List<Long>, val shown: Boolean, override val user: String = "") : ShopOp()

    /**
     * Fase 3 (83): "Vincular con su cuenta de Vitrina Pedidos" (o desvincular con [clientId] = null): la cuenta [customerId]
     * es el cliente [clientId] del negocio (ve sus puntos y, con crédito, pide fiao). [name], [phone] y [email] son los de la
     * cuenta (la nube pone el correo); [auto]: lo vinculó la nube sola porque el correo confirmado es el del cliente.
     */
    @Serializable @SerialName("shopLink")
    data class LinkShopCustomer(
        val customerId: Long, val clientId: Long?, val name: String = "", val phone: String = "", val email: String = "", val verified: Boolean = false,
        val auto: Boolean = false, override val user: String = "",
    ) : ShopOp()

    // ---------- Fiados de equipos (88) ----------

    /** Fiados de equipos: el equipo que se vende en cuotas (los aplica [Fiados] / FiadosRepo). */
    @Serializable
    sealed class FiadoOp : Op()

    /** El cliente del fiado: uno que ya existe ([clientId]) o uno nuevo con estos datos; la referencia y las fotos (nombres de imagen). */
    @Serializable
    data class FiadoClient(
        val clientId: Long? = null, val name: String, val phone: String = "", val email: String = "", val doc: String = "",
        val refName: String = "", val refPhone: String = "", val photoFront: String = "", val photoBack: String = "", val photoFace: String = "",
        /** WhatsApp automático (89): "Acepta recibir avisos por WhatsApp" (null = no se cambia). */
        val waOptIn: Boolean? = null,
    )

    /**
     * Un fiado nuevo: vende el equipo a crédito (sale del inventario como una venta; el inicial se cobra con [downMethod]) y
     * deja el plan de cuotas, el recargo, el contrato y las firmas. Devuelve el id del fiado.
     */
    @Serializable @SerialName("fiadoNew")
    data class SaveFiado(
        val client: FiadoClient, val productId: Long, val serial: String = "", val price: Long, val down: Long, val downMethod: String = PaymentMethods.CASH,
        val downAccountId: Long? = null, val downRef: String = "", val rate: Double, val count: Int, val freq: String, val freqDay: Int, val first: String,
        val lateFee: Long, val graceDays: Int, val contract: String = "", val signClient: String = "", val signSeller: String = "",
        val fiscal: FiscalChoice? = null, val deviceId: String = "", val userId: Long? = null, val user: String = "",
        /** Mejoras (90): los productos de más que se lleva en el mismo fiado (accesorios del inventario). */
        val extras: List<FiadoExtra> = emptyList(),
        /** El vendedor (su comisión sale al saldarse; null = quien lo hace) y el cobrador de la ruta (opcional). */
        val sellerId: Long? = null, val sellerName: String = "", val collectorId: Long? = null, val collectorName: String = "",
        /** Quién permitió fiar fuera de las reglas ("No fiar" o la regla del tipo de equipo), con su PIN o su carnet. */
        val authorizedBy: String = "",
    ) : FiadoOp()

    /** Un producto de más en el fiado (sin IMEI): cuántos y a cuánto cada uno. */
    @Serializable
    data class FiadoExtra(val productId: Long, val qty: Double = 1.0, val price: Long)

    /**
     * Cobrar: [fee] va al recargo (una venta aparte "Recargo por atraso") y lo demás a las cuotas (un abono a la venta del equipo,
     * de la cuota más vieja a la más nueva). Devuelve el id del cobro. Espera en la cola sin internet (también con recargo).
     * [discount]: al saldar antes, lo que se rebaja del interés que falta (Fiados.earlyDiscount o menos); [amount] es lo que
     * paga ya con el descuento. Baja la venta con una devolución del interés (con su nota de crédito si tiene e-CF).
     */
    @Serializable @SerialName("fiadoPay")
    data class CollectFiado(
        val fiadoId: Long, val amount: Long, val fee: Long = 0, val method: String, val accountId: Long? = null, val ref: String = "", val note: String = "",
        val deviceId: String = "", val userId: Long? = null, val user: String = "", val offline: Boolean = false, val discount: Long = 0,
        /** El e-CF de la venta del recargo que firmó el equipo sin internet (la nube lo guarda en vez de firmar otro). */
        val feeEcf: com.vitrinapos.fiscal.EcfIssued? = null,
    ) : FiadoOp()

    /** Reprogramar: lo que falta se reparte en un plan nuevo (sin interés nuevo). Los recargos de hasta hoy se quedan. */
    @Serializable @SerialName("fiadoPlan")
    data class RescheduleFiado(val fiadoId: Long, val count: Int, val freq: String, val freqDay: Int, val first: String, val reason: String, val user: String = "") : FiadoOp()

    /** Perdonar recargo (todo o una parte). */
    @Serializable @SerialName("fiadoWaive")
    data class WaiveFiadoFees(val fiadoId: Long, val amount: Long, val reason: String, val user: String = "") : FiadoOp()

    /**
     * Anular el fiado y que el equipo vuelva (al inventario si [restock]). Lo que falta deja de deberse. Lo ya pagado: si
     * [refund], se le devuelve con [refundMethod]; si no, se queda en el negocio. Es una devolución de la venta del equipo.
     */
    @Serializable @SerialName("fiadoCancel")
    data class CancelFiado(
        val fiadoId: Long, val reason: String, val refund: Boolean = false, val refundMethod: String = PaymentMethods.CASH, val restock: Boolean = true,
        val deviceId: String = "", val user: String = "",
        /**
         * Mejoras (90): lo que se queda el negocio por el uso (null = como antes: con [refund] nada, sin él todo lo pagado). Se le
         * devuelve lo pagado menos esto; con factura electrónica, la nota de crédito es por todo menos lo que se queda.
         */
        val keep: Long? = null,
    ) : FiadoOp()

    /**
     * Recuperar el equipo (90): vuelve al inventario como usado a [value] (su costo) y lo que debe baja ese valor. Lo que
     * quede: se sigue cobrando (en Por cobrar) o, con [forgive], se perdona (con permiso del dueño: [authorizedBy]).
     * [condition]: BUENO, REGULAR o DANADO.
     */
    @Serializable @SerialName("fiadoRecover")
    data class RecoverFiado(
        val fiadoId: Long, val condition: String, val value: Long, val forgive: Boolean = false, val reason: String = "", val authorizedBy: String = "",
        val deviceId: String = "", val user: String = "",
    ) : FiadoOp()

    /** El cobrador de la ruta de un fiado (null = ninguno). */
    @Serializable @SerialName("fiadoCollector")
    data class SetFiadoCollector(val fiadoId: Long, val collectorId: Long?, val collectorName: String = "", val user: String = "") : FiadoOp()

    /** Devolver lo que un cliente pagó de más en línea (de la caja o de una cuenta del banco): el aviso se quita. */
    @Serializable @SerialName("fiadoOverpayBack")
    data class RefundFiadoOverpay(val payId: Long, val method: String, val accountId: Long? = null, val deviceId: String = "", val user: String = "") : FiadoOp()

    /** Un mensaje que mandó un cliente por WhatsApp (lo anota la nube al recibirlo). Devuelve su id. */
    @Serializable @SerialName("clientMsg")
    data class SaveClientMsg(val clientId: Long?, val fiadoId: Long?, val phone: String, val text: String) : FiadoOp()

    /** Marcar un mensaje de cliente como visto o respondido. */
    @Serializable @SerialName("clientMsgState")
    data class SetClientMsg(val id: Long, val status: String, val user: String = "") : FiadoOp()

    /** Las firmas del contrato (cliente y vendedor; vacío = no se cambia). */
    @Serializable @SerialName("fiadoSign")
    data class SignFiado(val fiadoId: Long, val client: String = "", val seller: String = "", val user: String = "") : FiadoOp()

    /** Anotar un mensaje que se le mandó (WhatsApp o correo) o una nota en el historial. */
    @Serializable @SerialName("fiadoLog")
    data class LogFiado(val fiadoId: Long, val kind: String, val text: String, val user: String = "") : FiadoOp()

    /** Las fotos del cliente (cédula de frente, de reverso y la del cliente; null = no se cambia). */
    @Serializable @SerialName("fiadoPhotos")
    data class SetFiadoPhotos(val fiadoId: Long, val front: String? = null, val back: String? = null, val face: String? = null, val user: String = "") : FiadoOp()

    /** "Pagué por transferencia": el comprobante que sube el cliente desde su página (lo anota la nube). Devuelve su id. */
    @Serializable @SerialName("fiadoProof")
    data class SaveFiadoProof(val fiadoId: Long, val amount: Long, val photo: String, val note: String = "") : FiadoOp()

    /** Aprobar (se cobra como transferencia a la cuenta [accountId]) o rechazar el comprobante de un cliente. */
    @Serializable @SerialName("fiadoProofOk")
    data class DecideFiadoProof(val proofId: Long, val approve: Boolean, val accountId: Long? = null, val reason: String = "", val deviceId: String = "", val user: String = "") : FiadoOp()

    // ---------- Farmacia: seguros (ARS), 1.72 ----------

    /** Una ARS con la que trabaja el negocio (nueva o cambiada). Devuelve su id. */
    @Serializable @SerialName("insurer")
    data class SaveInsurer(
        val id: Long?, val name: String, val rnc: String, val coveragePct: Int, val payDays: Int, val pharmacyCode: String = "",
        val portalUrl: String = "", val requireRx: Boolean = true, val active: Boolean = true,
    ) : Op()

    /** Marca (o corrige) la receta de una venta con seguro. */
    @Serializable @SerialName("insuranceRx")
    data class SetInsuranceRx(val authId: Long, val rx: Boolean, val doctor: String) : Op()

    /** Arma la reclamación de una ARS con sus autorizaciones por reclamar entre [from] y [to]. Devuelve su id. */
    @Serializable @SerialName("insuranceClaim")
    data class CreateInsuranceClaim(val insurerId: Long, val from: Long, val to: Long, val user: String = "") : Op()

    /** Pago de la ARS a una reclamación, con lo que glosó (no pagó) y por qué. Puede llegar en partes. */
    @Serializable @SerialName("insurancePay")
    data class PayInsuranceClaim(val claimId: Long, val paid: Long, val method: String, val glosses: List<InsuranceGloss> = emptyList(), val user: String = "") : Op()

    /** Deshace una reclamación sin pagos: sus autorizaciones vuelven a "por reclamar". */
    @Serializable @SerialName("insuranceClaimVoid")
    data class VoidInsuranceClaim(val claimId: Long) : Op()

    // ---------- Farmacia: lotes y vencimientos, 1.73 ----------

    /** Un lote de la existencia que ya hay (sin cambiar la existencia), o corrige uno. Devuelve su id. */
    @Serializable @SerialName("lot")
    data class SaveLot(val id: Long?, val productId: Long, val lot: String, val expiresAt: Long, val qty: Double) : Op()

    /** Saca un lote (o parte) del inventario: merma por vencimiento o devolución al proveedor. */
    @Serializable @SerialName("lotOut")
    data class RemoveLot(val lotId: Long, val qty: Double, val toSupplier: Boolean, val note: String = "", val user: String = "") : Op()

    // ---------- Cierre del año (68) ----------

    /**
     * Un equipo del negocio (nuevo con [id] null, o cambiado). [boughtOn] AAAA-MM-DD; [cost] sin ITBIS; [kind] uno de
     * [YearEnd.kinds] (de ahí sale la categoría de la DGII). Con [fromCash] lo que costó sale de la caja de este equipo
     * (se pagó ahí mismo, en vez de anotarlo como gasto). Devuelve su id.
     */
    @Serializable @SerialName("asset")
    data class SaveAsset(
        val id: Long?, val name: String, val kind: String, val boughtOn: String, val cost: Long, val disposedOn: String? = null,
        val note: String = "", val fromCash: Boolean = false, val deviceId: String = "", val user: String = "",
    ) : Op()

    /** Quita un equipo (se marca como quitado; no se borra). */
    @Serializable @SerialName("assetDelete")
    data class DeleteAsset(val id: Long, val user: String = "") : Op()

    /** Un préstamo del negocio (nuevo con [id] null, o cambiado). [principal]: lo que se debía al empezar a anotarlo. Devuelve su id. */
    @Serializable @SerialName("loan")
    data class SaveLoan(
        val id: Long?, val lender: String, val principal: Long, val rate: Double, val installment: Long, val dueDay: Int, val startOn: String,
        val note: String = "", val user: String = "",
    ) : Op()

    /** Quita un préstamo que no tiene cuotas pagadas. */
    @Serializable @SerialName("loanDelete")
    data class DeleteLoan(val id: Long, val user: String = "") : Op()

    /**
     * Paga una cuota: el [interest] es gasto ("Intereses") y el [capital] baja la deuda. [source]: CASH (sale de la caja de
     * este equipo), BANK (con [bank]) u OTHER (por fuera). Devuelve el id del pago.
     */
    @Serializable @SerialName("loanPay")
    data class PayLoan(
        val loanId: Long, val interest: Long, val capital: Long, val source: String, val bank: PayFrom? = null, val paidAt: Long = 0,
        val note: String = "", val deviceId: String = "", val user: String = "",
    ) : Op()

    /** Anula una cuota anotada por error (si salió de la caja, el efectivo vuelve a la caja abierta de este equipo). */
    @Serializable @SerialName("loanPayVoid")
    data class VoidLoanPayment(val id: Long, val deviceId: String = "", val user: String = "") : Op()

    /**
     * Lo que el dueño saca para él: no es gasto, baja lo que es suyo (capital). [source]: CASH (sale de la caja de este
     * equipo, como un retiro) o BANK (con [bank]). Devuelve el id del retiro.
     */
    @Serializable @SerialName("ownerDraw")
    data class AddOwnerDraw(
        val amount: Long, val source: String, val bank: PayFrom? = null, val note: String = "", val at: Long? = null,
        val deviceId: String = "", val user: String = "",
    ) : Op()

    /** Anula un retiro anotado por error (si salió de la caja, el efectivo vuelve a la caja abierta de este equipo). */
    @Serializable @SerialName("ownerDrawVoid")
    data class VoidOwnerDraw(val id: Long, val deviceId: String = "", val user: String = "") : Op()

    /** Cierra el año: lo de ese año (ventas, compras, gastos, caja, bancos, nómina, equipos, préstamos y retiros) ya no se cambia. */
    @Serializable @SerialName("yearClose")
    data class CloseYear(val year: Int, val note: String = "", val user: String = "") : Op()

    /** Reabre un año cerrado (solo el dueño; queda en la actividad). */
    @Serializable @SerialName("yearReopen")
    data class ReopenYear(val year: Int, val reason: String = "", val user: String = "") : Op()

    // ================= Carnet de permisos (87) =================

    /** Carnet de permisos: las aplica [StaffCards] (el carnet, Mi carnet y lo que queda anotado de cada autorización). */
    @Serializable
    sealed class StaffCardOp : Op()

    /**
     * Configuración → Carnet de permisos: encendido y las acciones que piden carnet y PIN ([StaffCards.pinActions], claves de
     * [AuthAction] separadas por coma). Al encenderlo, quien la aplica crea la llave del negocio (la primera vez).
     */
    @Serializable @SerialName("staffCardsCfg")
    data class SetStaffCards(val on: Boolean, val pinActions: List<String>, val by: String = "") : StaffCardOp()

    /** "Puede autorizar con carnet" en la ficha: [allow] 0 = lo que trae su rol, 1 = sí, 2 = no. */
    @Serializable @SerialName("staffCardAllow")
    data class SetStaffCard(val userId: Long, val allow: Int, val by: String = "") : StaffCardOp()

    /**
     * Imprimir carnet (uno o varios, "Imprimir todos"): a cada uno le sube el número (el carnet de antes deja de servir).
     * Devuelve {"id": "lo que lleva el carnet"}.
     */
    @Serializable @SerialName("staffCardNew")
    data class NewStaffCards(val userIds: List<Long>, val by: String = "") : StaffCardOp()

    /** "Anular (se perdió)": sube el número sin imprimir otro; el carnet perdido deja de servir en todos los equipos. */
    @Serializable @SerialName("staffCardVoid")
    data class VoidStaffCard(val userId: Long, val by: String = "") : StaffCardOp()

    /** Mi carnet la primera vez: le da su semilla (si ya tiene una no cambia nada). Cada quien la suya o quien maneja usuarios. */
    @Serializable @SerialName("staffCardSeed")
    data class EnsureStaffCardSeed(val userId: Long, val by: String = "") : StaffCardOp()

    /** Cambiar la llave de los carnets: todos los carnets impresos dejan de servir (Mi carnet sigue). */
    @Serializable @SerialName("staffCardKey")
    data class RotateStaffCardKey(val by: String = "") : StaffCardOp()

    /**
     * Una autorización (PIN del encargado, su carnet o Mi carnet): [action] es la clave de [AuthAction], [detail] lo que se
     * autorizó ("Venta #0128"), [cashier] quien la pidió, [byId]/[byName] quien autorizó, [method] [StaffCards.PIN],
     * [StaffCards.CARD] o [StaffCards.PHONE] y [withPin] si además puso su PIN. [at]: la hora del equipo (pudo estar sin
     * internet); [uid]: la misma autorización no se anota dos veces.
     */
    @Serializable @SerialName("authLog")
    data class LogAuthorization(
        val uid: String, val action: String, val detail: String = "", val cashier: String = "", val byId: Long? = null, val byName: String = "",
        val method: String, val withPin: Boolean = false, val cardNo: Long = 0, val deviceId: String = "", val at: Long = 0,
    ) : StaffCardOp()

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; classDiscriminator = "op" }
    }
}

/** Roles de usuario y lo que puede hacer cada uno. */
object Roles {
    const val ADMIN = "ADMIN"
    const val SELLER = "VENDEDOR"
    const val TECH = "TECNICO"
    /** Vender y cobrar en caja: cobra los pedidos que preparan los vendedores (y vende en su caja). */
    const val CASHIER = "CAJERO"
    /** Pedidos a domicilio (80): solo ve "Mis entregas" (los pedidos que le asignan), cobra allá y entrega el efectivo en la caja. */
    const val COURIER = "MENSAJERO"
    val all = listOf(ADMIN, SELLER, CASHIER, TECH, COURIER)

    fun label(r: String) = when (r) { ADMIN -> "Administrador"; SELLER -> "Vendedor"; TECH -> "Técnico"; CASHIER -> "Cajero"; COURIER -> "Mensajero (delivery)"; else -> r }

    /** El nombre corto (para los botones de elegir el rol). */
    fun short(r: String) = label(r).substringBefore(" (")

    fun description(r: String) = when (r) {
        ADMIN -> "Todo: configuración, usuarios, anular ventas, reportes y equipos de la red."
        SELLER -> "Vende, cotiza, atiende clientes, prepara pedidos para la caja y abre la caja. No anula ventas ni cambia la configuración."
        CASHIER -> "Cobra en la caja, también los pedidos que preparan los vendedores, y abre y cierra la caja. No cambia la configuración."
        TECH -> "Como vendedor, y además trabaja las órdenes del taller."
        COURIER -> "Solo ve Mis entregas: los pedidos que le asignan, la dirección y el teléfono del cliente. Cobra allá (efectivo, tarjeta, " +
            "transferencia o fiao) y entrega el efectivo en la caja. No ve costos, ventas ni reportes."
        else -> ""
    }
}

/** Lo que cada usuario puede ver y hacer. El administrador lo ajusta por usuario en Usuarios. */
enum class Permission(val title: String, val detail: String) {
    SELL("Vender y cobrar", "Pantalla Vender, cobro y escáner"),
    DISCOUNTS("Dar descuentos", "Hasta el tope de Configuración; más pide el PIN de un administrador"),
    CHANGE_PRICES("Cambiar precios al vender", "Modificar el precio de un artículo en el carrito"),
    SELL_NO_STOCK("Vender sin existencias", "Vender aunque el sistema diga que no hay stock"),
    SELL_CREDIT("Vender a crédito", "Cobrar a crédito a un cliente, dentro de su límite"),
    COLLECT("Cobrar abonos", "Recibir pagos de las ventas a crédito e imprimir el recibo"),
    CATALOG_EDIT("Crear y editar productos", "Agregar productos, precios, fotos y categorías"),
    COST_EDIT("Cambiar costos", "Ver y cambiar el costo de los productos, en su ficha y en Editar en hoja (el dueño y los administradores siempre pueden)"),
    ADJUST_STOCK("Inventario", "Ajustar existencias, conteo físico, mermas, IMEI y kardex"),
    PURCHASES("Compras", "Registrar compras a proveedores con su NCF y su costo"),
    CLIENTS("Clientes", "Ver y registrar clientes"),
    SUPPLIERS("Proveedores", "Ver y registrar proveedores"),
    QUOTES("Cotizaciones", "Crear y enviar cotizaciones"),
    SALES_HISTORY("Historial de ventas", "Ver las ventas anteriores"),
    VOID_SALES("Anular ventas", "Anular ventas y emitir notas de crédito"),
    RETURNS("Devoluciones", "Recibir devoluciones de una venta (todo o parte) y reembolsar"),
    CASH("Caja", "Abrir y cerrar la caja"),
    BANKS("Caja y bancos", "Ver los saldos de los bancos, crear cuentas, mover dinero y confirmar transferencias"),
    REPORTS("Reportes y ganancias", "Ver reportes, ganancias y costos"),
    AUDIT("Ver actividad", "Quién cambió precios, permisos, caja, anulaciones y borrados"),
    WORKSHOP("Taller", "Recibir equipos y cambiar su estado"),
    WORKSHOP_DELIVER("Entregar equipos", "Cobrar y entregar equipos del taller"),
    LABELS("Etiquetas", "Imprimir etiquetas de productos"),
    DELETE_RECORDS("Borrar registros", "Borrar productos, clientes, proveedores y cotizaciones"),
    FISCAL("Facturación electrónica", "Certificado, secuencias y comprobantes e-CF"),
    SETTINGS("Configuración del negocio", "Datos del negocio, impuestos, ticket, respaldo y estados del taller"),
    NETWORK("Trabajo en red", "Unir equipos y quitarles el acceso"),
    USERS("Usuarios y permisos", "Crear usuarios y cambiar lo que pueden hacer"),
    HR_STAFF("Recursos Humanos", "Ver y registrar empleados, su ficha, documentos, asistencia y horas extras"),
    HR_LEAVE("Aprobar permisos y vacaciones", "Dar permisos y aprobar o negar lo que piden los empleados"),
    HR_PAY("Salarios, nómina y préstamos", "Ver salarios, cédula y cuentas; pagar la nómina, dar préstamos y aumentos"),
    ORDER_PREPARE("Preparar pedidos", "Armar el pedido y enviarlo a la caja (Vender y cobrar en caja)"),
    ORDER_CHARGE("Cobrar pedidos", "Ver los pedidos por cobrar, cobrarlos, llamarlos y anularlos"),
    ORDER_DELIVER("Entregar pedidos", "Despacho: marcar como entregados los pedidos pagados"),
    CLIENT_CREDIT("Saldo a favor de clientes", "Dar saldo a un cliente, devolverle su saldo en efectivo o quitárselo"),
    PERSONAL_DEBTS("Cuentas personales del dueño", "Ver y anotar lo que le deben al dueño de su dinero (no es del negocio). Solo los administradores lo traen"),
    DELIVER("Entregar pedidos a domicilio", "Mis entregas: salir con el pedido, cobrar en la puerta y entregarlo (el mensajero)"),
    WHOLESALE("Vender al por mayor", "Usar el botón \"Por mayor\" en Vender (sin él, pide el PIN de un encargado)"),
    FIADOS("Fiados de equipos", "Fiar equipos en cuotas, reprogramar, perdonar recargos, anular y aprobar comprobantes (cobrar cuotas va con Cobrar abonos)"),
    // Masajes (96): para la terapeuta. Con él solo ve "Mi agenda", aunque tenga otros permisos (ver SpaMine).
    SPA_OWN("Solo mi agenda", "Masajes: entra y solo ve sus citas de hoy y mañana, marca Llegó, En cabina y Terminar y anota la nota de la sesión. No ve la caja, ni precios, ni reportes"),
}

object Permissions {
    private val seller = setOf(Permission.SELL, Permission.DISCOUNTS, Permission.CLIENTS, Permission.QUOTES, Permission.SALES_HISTORY, Permission.CASH, Permission.LABELS, Permission.COLLECT)

    /** Vender y cobrar en caja: lo de los pedidos que trae cada rol (el vendedor prepara, el cajero cobra; los dos entregan). */
    private fun orderDefaults(role: String?): Set<Permission> = when (role) {
        null, Roles.ADMIN -> setOf(Permission.ORDER_PREPARE, Permission.ORDER_CHARGE, Permission.ORDER_DELIVER)
        Roles.CASHIER -> setOf(Permission.ORDER_CHARGE, Permission.ORDER_DELIVER)
        // El mensajero (77) no toca los pedidos de la caja: solo sus entregas a domicilio.
        Roles.COURIER -> emptySet()
        else -> setOf(Permission.ORDER_PREPARE, Permission.ORDER_DELIVER)
    }

    /** Lo que trae cada rol de entrada. */
    fun defaults(role: String?): Set<Permission> = when (role) {
        null, Roles.ADMIN -> Permission.entries.toSet()
        Roles.TECH -> seller + Permission.WORKSHOP + Permission.WORKSHOP_DELIVER + Permission.FIADOS + orderDefaults(role)
        Roles.CASHIER -> seller - Permission.QUOTES + Permission.RETURNS + orderDefaults(role)
        // Pedidos a domicilio (80): el mensajero solo entrega (Mis entregas); no vende, ni ve costos ni reportes.
        Roles.COURIER -> setOf(Permission.DELIVER)
        else -> seller + orderDefaults(role)
    }

    /**
     * Marca de los permisos guardados desde que existen los de los pedidos. Los guardados antes (sin la marca) reciben los
     * de los pedidos que trae su rol; así un vendedor con permisos a su medida puede preparar pedidos sin que haya que
     * volver a guardarlo. Los equipos viejos ignoran la marca.
     */
    const val ORDERS_MARK = "PEDIDOS"

    /** Permisos guardados del usuario ("" = los de su rol). El administrador siempre lo tiene todo. */
    fun effective(role: String?, stored: String): Set<Permission> {
        if (role == null || role == Roles.ADMIN || stored.isBlank()) return defaults(role)
        val names = stored.split(',').map { it.trim() }
        val set = names.mapNotNull { n -> Permission.entries.firstOrNull { it.name == n } }.toSet()
        return if (ORDERS_MARK in names || names == listOf("NONE")) set else set + orderDefaults(role)
    }

    fun encode(set: Set<Permission>) = (Permission.entries.filter { it in set }.map { it.name } + ORDERS_MARK).joinToString(",")
}

fun can(role: String?, p: Permission, stored: String = ""): Boolean = p in Permissions.effective(role, stored)
