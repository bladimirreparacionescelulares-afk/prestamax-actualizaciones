package com.vitrinapos.net

import com.vitrinapos.data.Op
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

const val SYNC_PORT = 8740
const val DISCOVERY_PORT = 8741
const val PROTOCOL_VERSION = 1

/**
 * Lo que entiende el equipo principal de la red, en cada respuesta (ver [ApiResponse.level]). Los principales de antes no
 * lo mandan (0).
 * - 2: Vender y cobrar en caja (los pedidos y anotar los equipos).
 * - 3: Áreas del negocio (crear áreas y asignar productos, equipos y empleados).
 * - 4: Recursos Humanos (empleados sin entrada, permisos y vacaciones, préstamos, aumentos y documentos).
 * - 5: Modo ponchador (marcas con foto desde un ponchador, PIN de ponchar, carnets y anular marcas).
 * - 6: Entrar mercancía desde la factura del suplidor (y lo que se recuerda de sus artículos).
 * - 7: Enviar productos a la báscula de etiquetas y traerlos de ella.
 * - 8: Traer de la báscula cambia el nombre, el precio y los días, y crea los productos sin contar existencia.
 * - 9: Traer de la báscula une un producto con el de Vitrina del mismo nombre (le pone el número de la báscula).
 * - 10: Importar productos por peso con su número de báscula y "Ponerles número" al terminar.
 * - 11: Pedidos por recibir ("Convertir en compra" en el pedido sugerido).
 * - 12: Ofertas (precio de antes tachado) y saldo a favor de los clientes (cobrar con saldo, guardar el cambio, darlo y devolverlo).
 * - 13: Servicios con precio y costo al vender y piezas y servicios dentro de la orden del taller.
 * - 14: Carnicería: "La compro por" y "Se despieza" en la ficha y despiezar una pieza en sus cortes.
 * - 15: Bajas sin perder el historial: desactivar, reactivar y eliminar usuarios, archivar clientes y "Quitar saldo".
 * - 16: Cierre del año: equipos del negocio, préstamos y sus cuotas, retiros del dueño y cerrar o reabrir el año.
 * - 17: Taller: el abono que ya estaba en la caja, un abono más a la orden y la nota de la orden (con su historial).
 * - 18: Deudas sin venta: de antes, préstamos del negocio y personales, con su interés, sus cuotas y sus abonos.
 * - 19: Taller: reingresar un equipo (la orden de la que volvió y por qué: garantía, otro arreglo o solo revisión).
 * - 20: Descuento de productos (un por ciento aparte de la oferta) y "Poner descuento" a varios.
 * - 21: Caja: "Anotar conteo (sin cerrar)" (conteos de prueba que no mueven dinero).
 * - 22: Taller: fotos en cualquier momento, diagnóstico del técnico y presupuesto aprobado.
 * - 23: Envases retornables: depósitos en la venta, devolver envases, el camión del proveedor y el conteo.
 * - 24: Puntos para clientes: ganar y usar puntos en las ventas y ajustarlos a mano.
 * - 25: Recibir mercancía contra el pedido con el escáner (lo recibido se guarda en el pedido y "Terminar" entra la compra).
 * - 26: Promociones de supermercado: 3x2, combos, % a una categoría, la segunda a %, cupones y por horario.
 * - 27: Reportes de súper: "No volver a pedir" (el producto no sale en el pedido sugerido).
 * - 28: Recetas y producción: la receta del producto, producir por tandas y lo que se prepara al venderlo.
 * - 29: Pedidos a domicilio: el pedido, el mensajero (salir, cobrar en la puerta, devolver), su efectivo en la caja y su ubicación.
 * - 30: Vitrina Pedidos: los pedidos por el enlace del negocio (aceptar, rechazar, bloquear un teléfono y "en la app").
 * - 33: Cambiar por otro producto: la devolución deja un vale de cambio (se cobra con él, se devuelve o pasa al saldo).
 * - 34: Taller: novedad al cliente (el mensaje que ve en la página de su orden).
 * - 35: Venta al por mayor: el precio por mayor del producto, el cliente por mayor y la venta por mayor.
 * - 36: Carnet de permisos: el carnet de cada encargado, Mi carnet y lo que queda anotado de cada autorización.
 * - 37: Fiados de equipos: el fiado (venta a crédito del equipo con su plan de cuotas), cobrar cuotas y recargos, reprogramar,
 *   anular, firmar el contrato y los comprobantes de transferencia del cliente. Mejoras (migración 90, el mismo nivel: todavía
 *   no se publicó): varios productos, vendedor y cobrador, recuperar el equipo, anular quedándose una parte, devolver pagos de
 *   más y los mensajes de los clientes.
 * - 38: Ponerse al día al actualizar: un equipo pide de nuevo, desde el inicio, solo las tablas que su versión anterior no
 *   conocía o que tienen columnas nuevas ("changes" con [ApiRequest.tables]).
 * - 39: Dos equipos cambiando el mismo producto o cliente: la ficha manda lo que se veía al abrirla ("was") y el principal
 *   guarda solo lo que se cambió (ver [com.vitrinapos.data.EditMerge]). A uno de antes no se le manda (guarda todo, como antes).
 * - 40: Menos cosas que piden internet: lo que se cobró sin internet con saldo a favor o puntos (si al llegar el cliente ya
 *   tenía menos, la venta queda y lo de más queda "por revisar"), la entrega del taller hecha sin internet (con su e-CF
 *   firmado en el equipo) y el recargo de un fiado cobrado sin internet.
 * - 42: Vitrina Pedidos: la nota de cada producto en las líneas del pedido a domicilio y el comprobante con RNC (crédito
 *   fiscal) que se elige al cobrarlo.
 * - 43: Reservas en línea separadas: cada módulo (lavadero y masajes) con su página y sus ajustes (bookingWash y
 *   bookingSpa) y "Se reserva en Masajes" en el servicio (bookSpa). A uno de antes no se le manda (los perdería).
 * - 44: Lo privado de Recursos Humanos en la red del local: el equipo abre en el principal la sesión de quien entró con su
 *   PIN ("hrLogin" y "hrLogout", con [ApiRequest.session]) y el principal le manda salarios, cédulas y la nómina según ella
 *   ([com.vitrinapos.data.HrPrivacy], como la nube). Un equipo de antes (sin [ApiRequest.level]) los recibe escondidos.
 * - 45: Dejar el cambio como saldo a favor sin internet: la venta llega con el cambio guardado (si el cliente ya no existe,
 *   la venta queda, el dinero queda en la caja y el cambio queda "por revisar"). A uno de antes no se le manda (rechazaría la venta).
 * - 46: Masajes: horas bloqueadas de un terapeuta en la agenda (bloquear y quitar, tabla spaBlock). A uno de antes no se le
 *   manda (no las entiende): esperan en la cola hasta que lo actualicen.
 * - 47: Masajes, recordatorio de la cita por WhatsApp automático: quitar el aviso de "quiere cambiarla" (✕ en la agenda, con
 *   [com.vitrinapos.data.Op.SetAppointmentWa]). A uno de antes no se le manda (no conoce la operación): espera en la cola.
 * - 48: Masajes, clientes que faltan: perdonar las faltas de un cliente ([com.vitrinapos.data.Op.ForgiveNoShows], tabla
 *   noShowPardon). A uno de antes no se le manda (no conoce la operación): espera en la cola.
 * - 49: Masajes, extras dentro de la cita: los extras de los servicios ([com.vitrinapos.data.Op.SaveSpaExtra]), la cita con sus
 *   extras y la reserva del mostrador con extras. A uno de antes no se le manda (guardaría la cita sin ellos): espera en la cola.
 * - 50: Masajes: la nota de cada sesión (zonas, presión, aceite y "para la próxima", tabla spaNote, con
 *   [com.vitrinapos.data.Op.SaveSpaNote]). A uno de antes no se le manda (no conoce la operación): espera en la cola.
 */
const val NET_LEVEL = 50
const val NET_LEVEL_ORDERS = 2
/** Desde este nivel el principal entiende las áreas del negocio. */
const val NET_LEVEL_AREAS = 3
/** Desde este nivel el principal entiende Recursos Humanos. */
const val NET_LEVEL_HR = 4
/** Desde este nivel el principal entiende el modo ponchador. */
const val NET_LEVEL_PONCHADOR = 5
/** Desde este nivel el principal entiende entrar mercancía desde la factura del suplidor. */
const val NET_LEVEL_ECF_GOODS = 6
/** Desde este nivel el principal entiende enviar productos a la báscula de etiquetas. */
const val NET_LEVEL_SCALE_SEND = 7
/** Desde este nivel el principal trae de la báscula con nombres distintos y sin contar existencia. */
const val NET_LEVEL_SCALE_IMPORT = 8
/** Desde este nivel el principal une lo traído de la báscula con un producto de otro número ("Sí, unir"). */
const val NET_LEVEL_SCALE_JOIN = 9
/** Desde este nivel el principal importa el número de báscula y les pone número a los pesables ("Ponerles número"). */
const val NET_LEVEL_SCALE_CODES = 10
/** Desde este nivel el principal guarda los pedidos por recibir ("Convertir en compra" en el pedido sugerido). */
const val NET_LEVEL_PURCHASE_ORDERS = 11
/** Desde este nivel el principal entiende las ofertas y el saldo a favor de los clientes. */
const val NET_LEVEL_CREDIT = 12
/** Desde este nivel el principal entiende las piezas del taller y los servicios con precio y costo al vender. */
const val NET_LEVEL_WORKSHOP = 13
/** Desde este nivel el principal entiende la carnicería (comprar por kilo, piezas para despiezar y despiezar). */
const val NET_LEVEL_MEAT = 14
/** Desde este nivel el principal desactiva y elimina usuarios, archiva clientes y quita saldo a favor. */
const val NET_LEVEL_BAJAS = 15
/** Desde este nivel el principal entiende el cierre del año (equipos, préstamos, retiros del dueño y cerrar el año). */
const val NET_LEVEL_YEAR_END = 16
/** Desde este nivel el principal entiende el abono que ya estaba en la caja, "+ Abono" en la orden y la nota de la orden. */
const val NET_LEVEL_REPAIR_NOTE = 17
/** Desde este nivel el principal entiende las deudas sin venta (de antes, préstamos del negocio y personales). */
const val NET_LEVEL_DEBTS = 18
/** Desde este nivel el principal guarda de qué orden volvió un equipo y por qué (reingresar). */
const val NET_LEVEL_REPAIR_RETURN = 19
/** Desde este nivel el principal entiende el descuento de productos y "Poner descuento" a varios. */
const val NET_LEVEL_DISCOUNT = 20
/** Desde este nivel el principal anota los conteos de prueba de la caja ("Anotar conteo (sin cerrar)"). */
const val NET_LEVEL_CASH_COUNT = 21
/** Desde este nivel el principal guarda las fotos de la orden, el diagnóstico del técnico y el presupuesto aprobado. */
const val NET_LEVEL_REPAIR_INFO = 22
/** Desde este nivel el principal entiende los envases retornables (depósitos en la venta, devolverlos, camión y conteo). */
const val NET_LEVEL_ENVASES = 23
/** Desde este nivel el principal entiende los puntos para clientes (pagar con puntos y ajustarlos a mano). */
const val NET_LEVEL_LOYALTY = 24
/** Desde este nivel el principal entiende recibir mercancía con el escáner (guardar lo recibido y terminar). */
const val NET_LEVEL_RECEIVING = 25
/** Desde este nivel el principal guarda las promociones (y cuántas veces se usa cada una). */
const val NET_LEVEL_PROMOS = 26
/** Desde este nivel el principal guarda "No volver a pedir" en el producto (Reportes → No se mueven). */
const val NET_LEVEL_NO_REORDER = 27
/** Desde este nivel el principal entiende las recetas y la producción (panadería y comida preparada). */
const val NET_LEVEL_RECIPES = 28
/** Desde este nivel el principal entiende los pedidos a domicilio y el mensajero. */
const val NET_LEVEL_DELIVERY = 29
/** Desde este nivel el principal entiende Vitrina Pedidos (los pedidos por el enlace del negocio). */
const val NET_LEVEL_SHOP = 30
/** Desde este nivel el principal entiende las cuentas de Vitrina Pedidos (bloquear también la cuenta del cliente). */
const val NET_LEVEL_CUSTOMERS = 31
/** Desde este nivel el principal entiende la fase 3 de Vitrina Pedidos (vincular la cuenta con un cliente: puntos, fiao y tarjeta en la app). */
const val NET_LEVEL_SHOP_PAY = 32
/** Desde este nivel el principal entiende el vale de cambio ("Cambiar por otro producto" en la devolución). */
const val NET_LEVEL_CHANGE_VOUCHER = 33
/** Taller (85): cobrar juntos varios equipos del mismo cliente (una sola venta). */
const val NET_LEVEL_REPAIRS_TOGETHER = 34
/** Taller (85, mismo nivel que cobrar juntos): desde este nivel el principal entiende la novedad al cliente del taller ("Enviar novedad"). */
const val NET_LEVEL_REPAIR_NEWS = 34
/** Desde este nivel el principal entiende la venta al por mayor (precio por mayor del producto, cliente por mayor y venta por mayor). */
const val NET_LEVEL_WHOLESALE = 35
/** Desde este nivel el principal entiende los carnets de permisos (el carnet, Mi carnet y las autorizaciones anotadas). */
const val NET_LEVEL_STAFF_CARD = 36
/** Desde este nivel el principal entiende los fiados de equipos (venta en cuotas con contrato y recordatorios). */
const val NET_LEVEL_DEVICE_CREDIT = 37
/** Desde este nivel el principal da los cambios de solo algunas tablas (un equipo que se actualizó se pone al día). */
const val NET_LEVEL_RESYNC = 38
/** Desde este nivel el principal junta lo que cambiaron dos equipos en el mismo producto o cliente ([com.vitrinapos.data.EditMerge]). */
const val NET_LEVEL_FIELD_MERGE = 39
/** Desde este nivel el principal acepta lo cobrado sin internet con saldo a favor o puntos, la entrega del taller y el recargo de un fiado. */
const val NET_LEVEL_OFFLINE_MORE = 40
/** Desde este nivel el principal guarda la nota de cada producto del pedido y la factura con RNC elegida al cobrarlo. */
const val NET_LEVEL_LINE_NOTES = 42
/** Desde este nivel el principal guarda las páginas de reservas de cada módulo y "Se reserva en Masajes" en el servicio. */
const val NET_LEVEL_BOOKING_SPLIT = 43
/** Desde este nivel el principal abre la sesión de quien entra con su PIN y manda lo privado de Recursos Humanos según ella. */
const val NET_LEVEL_HR_LOCAL = 44
/** Desde este nivel el principal acepta el cambio que se dejó como saldo a favor sin internet. */
const val NET_LEVEL_CHANGE_OFFLINE = 45
/** Desde este nivel el principal guarda las horas bloqueadas de los terapeutas en la agenda de masajes. */
const val NET_LEVEL_SPA_AGENDA = 46
/** Desde este nivel el principal anota lo de los recordatorios de las citas por WhatsApp (quitar el aviso de "quiere cambiarla"). */
const val NET_LEVEL_SPA_WA = 47
/** Desde este nivel el principal anota las faltas perdonadas de los clientes de masajes ("Perdonar las faltas"). */
const val NET_LEVEL_SPA_NOSHOW = 48
/** Desde este nivel el principal guarda los extras de los servicios de masajes y los de cada cita. */
const val NET_LEVEL_SPA_EXTRAS = 49
/** Desde este nivel el principal guarda las notas de las sesiones de masajes (y "Solo mi agenda" de la terapeuta). */
const val NET_LEVEL_SPA_NOTES = 50

@Serializable
data class PairRequest(
    val deviceId: String, val name: String, val platform: String, val version: Int = PROTOCOL_VERSION,
    /** Llave pública de un solo uso del equipo nuevo (vacía en equipos de antes de la fase 2 de seguridad). */
    val pub: String = "",
)

@Serializable
data class PairResponse(
    val keyHex: String, val serverId: String, val serverName: String, val epoch: String,
    /** Con intercambio de llaves: la pública del principal y la llave del equipo cifrada con la llave común ([keyHex] vacío). */
    val pub: String = "", val boxed: String = "",
)

@Serializable
data class ApiRequest(
    val type: String,
    val since: Long = 0,
    val opId: String = "",
    val op: Op? = null,
    val name: String = "",
    val data: String = "",
    /** Usuario que hizo la operación en el equipo (para la actividad). */
    val user: String = "",
    /** Su número (equipos nuevos): el principal revisa que exista, esté activo y tenga el permiso. */
    val userId: Long? = null,
    /** PIN de quien hace la operación sin haber entrado a la app (ponchar desde la pantalla de entrada). */
    val pin: String = "",
    /** Primera descarga de un equipo: sin el historial viejo (2.7f). */
    val recent: Boolean = false,
    /** Ventas viejas que el equipo pide al abrirlas (2.7f). */
    val history: HistoryQuery? = null,
    /** "changes" de solo estas tablas (vacío: todas). Un equipo que se actualizó vuelve a pedir lo que no conocía ([SchemaSync]). */
    val tables: List<String> = emptyList(),
    /** Red del local (44): la sesión que abrió en el principal quien entró con su PIN en este equipo ("hrLogin"). */
    val session: String = "",
    /** Red del local: lo que entiende el equipo que pide ([NET_LEVEL]); 0 = un equipo de antes (no lo manda). */
    val level: Int = 0,
)

/** Pedido de ventas viejas: una venta (por id o número), o las anteriores a [before] (de un cliente o todas). */
@Serializable
data class HistoryQuery(val before: Long? = null, val limit: Int = 200, val saleId: Long? = null, val number: Long? = null, val clientId: Long? = null)

@Serializable
data class Change(val t: String, val k: String, val row: JsonObject? = null)

@Serializable
data class ApiResponse(
    val ok: Boolean = true,
    val error: String = "",
    /** Por qué no se pudo (como en la nube): 422 = una regla no lo permite. Así la caja sabe si reintentar. */
    val code: Int = 0,
    val result: JsonElement = JsonNull,
    val epoch: String = "",
    val last: Long = 0,
    val more: Boolean = false,
    val changes: List<Change> = emptyList(),
    val data: String = "",
    /**
     * Venta reenviada que ya estaba aplicada con otro comprobante (2.7b): el e-NCF que el equipo firmó sin conexión
     * no se usó y queda para anular ante la DGII.
     */
    val orphanEncf: String = "",
    /** Versión mínima obligatoria (solo en la nube, con los cambios): null si no se pide ninguna. */
    val required: MinVersionInfo? = null,
    /** Red del local: lo que entiende el principal ([NET_LEVEL]); 0 = un principal de antes (no lo manda). */
    val level: Int = 0,
    /** Red del local: la versión de la app del principal ("1.82.0"; vacía en un principal de antes). */
    val version: String = "",
    /**
     * Solo en la nube, con los cambios: el plan del negocio como está ahora (estado, hasta cuándo, módulos). Así un pago
     * aprobado, o un plan que venció, se ve en el equipo sin esperar a renovar la ficha. null en un servidor de antes.
     */
    val entitlements: Entitlements? = null,
    /**
     * Número del plan en la nube: sube cada vez que el panel o un pago lo cambian. El equipo lo devuelve al esperar cambios
     * (&plan=N); si ya es otro, la nube responde enseguida con el plan nuevo.
     */
    val planRev: Long = 0,
    /**
     * En la nube (y en la red del local desde el nivel 44), con los cambios de un equipo compartido: con qué nivel de
     * Recursos Humanos van las filas ([com.vitrinapos.data.HrPrivacy], según quién entró en el equipo). null: completas
     * (un servidor o un principal de antes, o el celular personal de un empleado, que tiene su propia regla).
     */
    val privacy: Int? = null,
    /** Con [privacy]: alguna fila de esta página llegó sin lo privado (o no llegó). */
    val redacted: Boolean = false,
)

/**
 * La petición salió pero no llegó la respuesta (se cortó o tardó demasiado): pudo haberse aplicado (2.7b).
 * Quien la recibe no debe dar por hecho que no pasó nada: reintenta la misma operación (no se duplica) o la deja por confirmar.
 */
class MaybeDeliveredException(message: String) : java.io.IOException(message)

/** Respuesta del principal cuando un equipo pregunta por la red quién es el principal. */
@Serializable
data class DiscoveryInfo(val name: String, val port: Int, val serverId: String, val platform: String, val level: Int = 0, val version: String = "")

data class FoundServer(val host: String, val info: DiscoveryInfo)
