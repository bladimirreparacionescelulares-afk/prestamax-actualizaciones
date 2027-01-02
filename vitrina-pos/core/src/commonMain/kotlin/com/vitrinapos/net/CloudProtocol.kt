package com.vitrinapos.net

import com.vitrinapos.data.Op
import kotlinx.serialization.Serializable

/*
 * Protocolo de la nube (servidor 2.0): lo comparten la app (CloudClient) y el servidor.
 * Todo viaja como JSON por HTTPS.
 */


@Serializable data class SignupRequest(
    val email: String, val password: String, val name: String, val businessName: String, val businessType: String = "",
    val ownerPin: String, val deviceName: String = "", val platform: String = "",
    /** Plan elegido al crear la cuenta (vacío = el de prueba del servidor). */
    val plan: String = "",
    /** "mensual" o "anual", como lo eligió al crear la cuenta. */
    val period: String = "",
)
/** Un plan que se ofrece al crear la cuenta. Precios en centavos (0 = sin precio publicado). */
@Serializable data class PublicPlan(
    val id: String, val name: String, val description: String = "", val monthly: Long = 0, val yearly: Long = 0,
    val maxDevices: Int = 1, val maxUsers: Int = 0, val maxBranches: Int = 1, val modules: List<String> = emptyList(),
    /** Tipo de negocio del plan: GENERAL, PHARMACY, CARWASH o SPA. */
    val kind: String = "GENERAL",
    /** El recomendado entre los de su tipo. */
    val recommended: Boolean = false,
)
@Serializable data class PublicPlans(val trialDays: Int, val plans: List<PublicPlan>)
/** [code], [backup] y [ticket]: el segundo paso si la cuenta tiene la verificación en dos pasos (ver [SecondStep]). */
@Serializable data class LoginRequest(val email: String, val password: String, val deviceName: String, val platform: String = "", val businessId: Long? = null, val branchId: Long? = null, val code: String = "", val backup: Boolean = false, val ticket: String = "")
@Serializable data class DeviceCredentials(
    val deviceId: String, val deviceSecret: String, val businessId: Long, val businessName: String, val mustChangePassword: Boolean = false,
    /** Celular propio de un empleado: en este equipo solo entra ese usuario. */
    val memberUserId: Long? = null,
)
@Serializable data class TokenRequest(val deviceId: String, val deviceSecret: String)
@Serializable data class TokenResponse(val token: String, val expires: Long, val epoch: String, val entitlements: Entitlements, val deviceName: String, val branchId: Long = 1)
@Serializable data class UserLoginRequest(val userId: Long, val pin: String)
@Serializable data class UserTokenResponse(val token: String, val expires: Long, val userName: String, val role: String)
@Serializable data class OwnerLoginRequest(val email: String, val password: String, val businessId: Long? = null, val code: String = "", val backup: Boolean = false, val ticket: String = "")
@Serializable data class OwnerTokenResponse(val token: String, val expires: Long, val businessId: Long, val mustChangePassword: Boolean)
@Serializable data class OpRequest(val opId: String, val op: Op)
@Serializable data class ForgotRequest(val email: String)
@Serializable data class ResetRequest(val email: String, val code: String, val newPassword: String)
/** [deviceName]: el equipo desde donde se cambia (para el correo de aviso). */
@Serializable data class ChangePasswordRequest(val email: String, val oldPassword: String, val newPassword: String, val deviceName: String = "", val code: String = "", val backup: Boolean = false, val ticket: String = "")
@Serializable data class Message(val ok: Boolean = true, val message: String = "")
/** [code]: qué error es, para que la app no tenga que leer el texto (ver [ErrorCodes]); las apps de antes lo ignoran. */
/** [method] y [email]: con [ErrorCodes.TWO_STEP], cómo llega el código ("app" o "correo") y el correo tapado ("eld•••••@gmail.com"). */
@Serializable data class ErrorBody(val ok: Boolean = false, val error: String, val code: String? = null, val method: String? = null, val email: String? = null)
/** Los códigos de [ErrorBody.code]. */
object ErrorCodes {
    /** El plan ya tiene todos sus equipos: al entrar se ofrece "Quitar un equipo" y "cambia de plan". */
    const val DEVICE_LIMIT = "limite-equipos"
    /** La cuenta tiene la verificación en dos pasos y falta el código (401): la app muestra "Escribe el código". */
    const val TWO_STEP = "dos-pasos"
    /** El código del segundo paso no es correcto (401; el texto dice cuántos intentos quedan). */
    const val TWO_STEP_WRONG = "dos-pasos-mal"
    /** Demasiados códigos malos (423): 15 minutos sin poder probar otro. */
    const val TWO_STEP_LOCKED = "dos-pasos-bloqueo"
}

/**
 * Verificación en dos pasos al entrar con el correo del dueño en la app (maqueta S6). Los pedidos que dan acceso con el
 * correo y la contraseña llevan además el código ([LoginRequest.code], o uno de respaldo con backup = true). Si falta, la
 * nube contesta 401 con [ErrorCodes.TWO_STEP]. Con un código bueno, la respuesta trae en [HEADER] un pase de 10 minutos que
 * la app manda como ticket en los pedidos que siguen (elegir la sucursal, quitar un equipo, entrar otra vez): así el código
 * se escribe una sola vez. Las apps de antes no mandan nada de esto y reciben el 401 con [OLD_APP].
 */
object SecondStep {
    const val HEADER = "X-Vitrina-Paso2"
    /** Lo que lee una app que no sabe del segundo paso. */
    const val OLD_APP = "Tu cuenta tiene la verificación en dos pasos. Actualiza la app para entrar con la verificación en dos pasos."
    const val LENGTH = 6
}
@Serializable data class RenameRequest(val name: String)
/** Correo y contraseña para ver los negocios de la cuenta (antes de autorizar el equipo). */
@Serializable data class AccountRequest(val email: String, val password: String, val code: String = "", val backup: Boolean = false, val ticket: String = "")
/** Un negocio de la cuenta, para elegir con cuál trabajar en este equipo. */
@Serializable data class BusinessChoice(val id: Long, val name: String, val planName: String, val state: String, val devices: Int, val branches: Int = 1, val role: String = "Dueño")
// ---------- Empleados con su propio correo (2.3) ----------

/** El administrador invita a un usuario del negocio con su correo. */
@Serializable data class InviteRequest(val userId: Long, val email: String)
/** El empleado activa la invitación con el código del correo y su contraseña; este equipo queda autorizado. */
/** [stepCode], [stepBackup] y [ticket]: el segundo paso si la cuenta que ya existía tiene la verificación en dos pasos ([code] es el de la invitación). */
@Serializable data class AcceptInviteRequest(val email: String, val code: String, val password: String, val deviceName: String = "", val platform: String = "",
    val stepCode: String = "", val stepBackup: Boolean = false, val ticket: String = "")
/** Acceso por correo de un usuario del negocio. status: INVITADO o ACTIVO. */
/** Certificado digital (.p12 en base64 y su contraseña) que se sube a la nube (2.4). */
@Serializable data class CertUpload(val p12: String, val password: String)
/** Claves de un proveedor de cobros (Azul o CardNET). Viajan una vez a la nube, se guardan cifradas y nunca vuelven. */
@Serializable data class PayAccountReq(val provider: String, val env: String, val fields: Map<String, String>)
@Serializable data class PayProviderReq(val provider: String)
/** Tasa del dólar: la lectura más nueva de la nube (centavos de RD$ por US$1, sin margen; 0 = todavía no hay), de dónde y cuándo. */
@Serializable data class DollarRateInfo(val rate: Long = 0, val source: String = "bc", val at: Long = 0)

// ---------- WhatsApp automático (Meta WhatsApp Cloud API) ----------

/** Una plantilla en la pantalla: su texto de muestra, el interruptor y cómo está en Meta (WhatsAppAuto.APPROVED…). */
@Serializable data class WaTemplateInfo(val key: String, val title: String, val preview: String, val on: Boolean, val status: String, val note: String = "")

/**
 * Cómo está el WhatsApp automático del negocio (solo a quien maneja la configuración). Nunca trae la clave de acceso ni la
 * clave secreta de la app: solo si están guardadas. [webhookUrl] y [verifyToken]: lo que se pega en Meta para los avisos de
 * entregado y leído. [month]: mensajes del mes; [cost]: "US$3.80".
 */
@Serializable data class WaStatus(
    val on: Boolean = false, val number: String = "", val name: String = "", val check: String = "",
    val phoneNumberId: String = "", val wabaId: String = "", val tokenSaved: Boolean = false, val appSecretSaved: Boolean = false,
    val webhookUrl: String = "", val verifyToken: String = "", val month: Int = 0, val cost: String = "US$0.00", val rate: Double = 0.0113,
    val templates: List<WaTemplateInfo> = emptyList(),
)

/** Conectar o cambiar los datos de Meta. La clave vacía = se deja la que estaba (nunca vuelve a la app). */
@Serializable data class WaAccountReq(val phoneNumberId: String, val wabaId: String, val token: String = "", val appSecret: String = "", val rate: Double? = null)
@Serializable data class WaTestReq(val to: String)
@Serializable data class WaTemplateReq(val key: String, val on: Boolean)
/** "Recordar" con WhatsApp automático: la nube manda a los que puede y dice cuáles quedan para hacerlo a mano. */
@Serializable data class WaRemindReq(val ids: List<Long>)
/** [queued] (90): Meta estaba ocupado y el mensaje quedó en la fila: la nube lo vuelve a probar sola (no hay que mandarlo a mano). */
@Serializable data class WaRemindResult(val fiadoId: Long, val sent: Boolean, val reason: String = "", val queued: Boolean = false)
/** Responder a un mensaje de un cliente por WhatsApp automático (90; solo dentro de las 24 horas de su último mensaje). */
@Serializable data class WaReplyReq(val msgId: Long, val text: String)
@Serializable data class WaRemindReply(val results: List<WaRemindResult>)
/**
 * Masajes (93): un recordatorio de una cita por WhatsApp automático. [kind]: antes, dia o agendada; [status]: cómo va en Meta
 * (sent, delivered, read, failed) o en la nube (pendiente, fila, error); [at]: cuándo salió.
 */
@Serializable data class WaApptSend(val id: Long, val kind: String, val status: String, val at: Long)
@Serializable data class WaApptReply(val sends: List<WaApptSend>)
/** Pedido de un enlace de pago. [target]: RECEIVABLE, QUOTE o SALE (ver Payments). [detail]: renglones "nombre|monto". */
@Serializable data class PayLinkReq(
    val target: String, val clientId: Long? = null, val quoteId: Long? = null, val clientName: String, val phone: String,
    val concept: String, val detail: String = "", val amount: Long, val days: Int = 3,
)
@Serializable data class PayLinkMade(val code: String, val url: String)
/** Membresía que se cobra sola: el enlace para que el cliente guarde su tarjeta. [kind]: WASH o SPA. */
@Serializable data class AutoPayLinkReq(val kind: String, val memberId: Long)
@Serializable data class AutoPayLinkMade(val id: Long, val code: String, val url: String)
/** Quitar la tarjeta guardada de una membresía (la nube también la borra en el banco). */
@Serializable data class AutoPayIdReq(val id: Long)
/** Copia del certificado para firmar sin internet (contraseña y .p12, en base64). */
@Serializable data class CertCopyData(val data: String)
/** Excel del set de pruebas de la DGII (base64) y cómo enviarlo. */
@Serializable data class CertTestUpload(val name: String, val data: String)
@Serializable data class CertTestSend(val mode: String)
@Serializable data class CertTestReply(val set: com.vitrinapos.data.CertTestSet? = null)
@Serializable data class MemberInfo(val userId: Long, val email: String, val status: String, val since: Long)

/** Una sucursal del negocio, para elegir en cuál está el equipo al entrar. */
@Serializable data class BranchInfo(val id: Long, val name: String, val address: String = "")
@Serializable data class BranchesRequest(val email: String, val password: String, val businessId: Long)
@Serializable data class DeviceBranchRequest(val branchId: Long)
/** Otro negocio con la misma cuenta (correo y contraseña de esa cuenta). */
@Serializable data class NewBusinessRequest(
    val email: String, val password: String, val businessName: String, val businessType: String = "",
    val ownerName: String, val ownerPin: String, val deviceName: String = "", val platform: String = "",
    val plan: String = "", val period: String = "",
    val code: String = "", val backup: Boolean = false, val ticket: String = "",
)
/** "Quitar un equipo" al entrar (llegó al límite de equipos): el correo y la contraseña ya escritos y el negocio. */
@Serializable data class LoginDevicesRequest(val email: String, val password: String, val businessId: Long? = null, val code: String = "", val backup: Boolean = false, val ticket: String = "")
/** Un equipo del negocio para elegir cuál quitar. [version]: la de la app ("" si no se sabe). */
@Serializable data class LoginDevice(val id: String, val name: String, val platform: String, val version: String = "", val lastUse: Long? = null)
/** Quita [deviceId] del negocio para entrar en este equipo ([deviceName]). */
@Serializable data class RemoveLoginDeviceRequest(val email: String, val password: String, val businessId: Long? = null, val deviceId: String, val deviceName: String = "", val code: String = "", val backup: Boolean = false, val ticket: String = "")


/** Lo que el plan del negocio permite (módulos, equipos, usuarios) y su estado de pago. */
@Serializable
data class Entitlements(
    val plan: String,
    val planName: String,
    val state: String,
    /** Hasta cuándo puede vender sin pagar (fin de la prueba o del periodo pagado, más la gracia). */
    val until: Long?,
    val modules: List<String>,
    val maxDevices: Int,
    val maxUsers: Int,
    /** Sucursales que permite el plan (0 = sin límite). */
    val maxBranches: Int = 1,
    /**
     * Los módulos que el panel le sumó al plan (módulos extra; ya van también en [modules]). Con ellos la app muestra en
     * Configuración → Módulos y en Inventario lo que no es de su tipo de negocio (la báscula en una farmacia, por ejemplo).
     */
    val extras: List<String> = emptyList(),
    /**
     * Si el negocio está suspendido, por qué: "pago" (falta de pago: el dueño paga desde Mi plan y se reactiva solo) u "otra"
     * (solo Vitrina POS lo reactiva). Vacío si no está suspendido o el servidor es de antes.
     */
    val suspendedReason: String = "",
    /** Desde cuándo está suspendido (null si no lo está o no se sabe). */
    val suspendedSince: Long? = null,
    /** Cambiar de plan: la bajada programada ("Cambia a Masajes el 15 ene"): su plan, su nombre y el día que empieza. Vacío si no hay. */
    val scheduledPlan: String = "", val scheduledPlanName: String = "", val scheduledFrom: Long? = null,
)

/**
 * Versión mínima obligatoria que pide Vitrina POS (se pone en el panel). Desde [deadline], los equipos con una versión
 * menor que [minVersion] no pueden cobrar ni guardar cambios en la nube. Todos los campos tienen valor por defecto:
 * una app que no los conoce los ignora.
 */
@Serializable
data class MinVersionInfo(
    /** "1.80.0" (null = no se pide ninguna). */
    val minVersion: String? = null,
    /** Desde cuándo se deja de cobrar con una versión menor (null = solo se avisa). */
    val deadline: Long? = null,
    /** Mensaje del equipo de Vitrina POS para los negocios (puede ir vacío). */
    val message: String = "",
    /** La versión más nueva publicada que conoce la nube (para el botón "Actualizar ahora"). */
    val latest: String? = null,
    /** Enlace de WhatsApp de soporte (vacío si no hay). */
    val support: String = "",
)

/** Un equipo autorizado del negocio. */
@Serializable
data class Device(val id: String, val businessId: Long, val name: String, val platform: String, val created: Long, val lastUse: Long?, val revoked: Boolean, val branchId: Long = 1, val memberUserId: Long? = null)

/** Un error con el que se cerró la app en un equipo (2.7g): se manda a la nube al volver a abrirla. */
@Serializable
data class AppErrorReport(
    val type: String, val where: String = "", val screen: String = "", val stack: String = "", val version: String = "",
    val platform: String = "", val model: String = "", val at: Long = 0,
)

// ---------- Cobro del servicio (2.8) ----------

/** Un pago del plan. Estados: pendiente, aprobado, rechazado. Métodos: transferencia, azul, paypal, manual. */
@Serializable
data class PaymentInfo(
    val id: Long, val businessId: Long, val businessName: String, val plan: String, val months: Int, val amount: Long, val method: String,
    val reference: String, val state: String, val hasReceipt: Boolean, val note: String, val until: Long?, val at: Long, val resolvedAt: Long?,
    /** Pago en línea: la tarjeta ("Visa ••4021"), lo cobrado en dólares (PayPal, centavos) y el número de orden. */
    val card: String = "", val usd: Long = 0, val order: String = "",
    /** Cobro automático (renovación con la tarjeta guardada). */
    val auto: Boolean = false,
    /** Pago de un cambio de plan: el plan al que cambia ("" = pago del mismo plan). */
    val changeTo: String = "",
)

/** Una opción para pagar: meses, monto (centavos) y hasta cuándo queda pagado. */
@Serializable data class PayOption(val months: Int, val amount: Long, val until: Long, val saving: Long = 0, val usd: Long = 0)

/** Lo que ve el dueño en "Pagar tu plan". */
@Serializable
data class BillingView(
    val plan: String, val planName: String, val state: String, val until: Long?, val monthly: Long, val planMonthly: Long,
    val extras: List<Pair<String, Long>> = emptyList(), val options: List<PayOption> = emptyList(), val methods: List<String> = emptyList(),
    val accounts: String = "", val graceDays: Int = 5, val payments: List<PaymentInfo> = emptyList(),
    /** Tasa para PayPal: centavos de RD$ por US$1 (0 = sin PayPal). [cardBy]: "Azul", "CardNET" o "Práctica". */
    val rate: Long = 0, val cardBy: String = "",
    /** Renovación automática: la tarjeta guardada (null = no hay). */
    val autoRenew: AutoRenewInfo? = null,
    /** Se puede guardar una tarjeta para renovar solo (el cobro automático está encendido en Vitrina POS). */
    val autoAvailable: Boolean = false,
    /** Cómo se cambia la tarjeta: "sin-cobro" (se guarda sin cobrar nada) o "proximo-pago" (se guarda en el próximo pago). */
    val cardChange: String = "",
    /** El plan como está ahora (para que el equipo se ponga al día al abrir Pagar tu plan). null en un servidor de antes. */
    val entitlements: Entitlements? = null,
)

/**
 * La tarjeta guardada para renovar el plan solo (Cobros 2). Nunca lleva el número: solo la marca, los últimos 4 y el vencimiento.
 * [failed]: motivo del último cobro que no pasó (vacío = sin problemas); [retryAt]: cuándo se intenta otra vez;
 * [graceUntil]: hasta cuándo sigue funcionando el plan; [offNote]: por qué se apagó la renovación.
 */
@Serializable
data class AutoRenewInfo(
    val on: Boolean, val brand: String, val last4: String, val expires: String = "", val expired: Boolean = false, val provider: String = "",
    val months: Int = 1, val nextAt: Long? = null, val nextAmount: Long = 0, val failed: String = "", val retryAt: Long? = null,
    val graceUntil: Long? = null, val offNote: String = "", val practice: Boolean = false,
)
/** Encender o apagar la renovación automática de la tarjeta guardada. */
@Serializable data class AutoRenewSwitch(val on: Boolean)
/** Pedido de pago del plan en línea: [method] "tarjeta" o "paypal". */
@Serializable data class PlanPayRequest(val months: Int, val method: String)
@Serializable data class PlanPayStart(val url: String, val paymentId: Long)

/** Pago por transferencia: meses, referencia y la foto del comprobante (base64). */
@Serializable data class TransferRequest(val months: Int, val reference: String = "", val image: String)
