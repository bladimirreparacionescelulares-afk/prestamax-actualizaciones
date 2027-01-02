package com.vitrinapos

import com.vitrinapos.ui.screens.scaleOldPriceAlert
import com.vitrinapos.data.Permission

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Repository
import com.vitrinapos.data.fmtQty
import com.vitrinapos.db.Client
import com.vitrinapos.db.Product
import com.vitrinapos.data.fullName
import com.vitrinapos.data.sellPrice
import com.vitrinapos.platform.Platform
import com.vitrinapos.platform.PrinterDevice
import com.vitrinapos.print.Ticket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

sealed interface Screen {
    // Pestañas principales
    data object Home : Screen
    data object Catalog : Screen
    data object Pos : Screen
    data object Clients : Screen
    data object More : Screen
    data object Taller : Screen
    /** Recibir un equipo; [reentryOf]: reingresar el de esa orden, por [returnKind] (garantía, otro arreglo o solo revisión). */
    data class RepairReceive(val id: Long? = null, val reentryOf: Long? = null, val returnKind: String = "") : Screen
    data class RepairDeliver(val id: Long) : Screen
    /** Cobrar juntos varios equipos del mismo cliente (85): una sola venta, un ticket y una factura. */
    data class RepairDeliverMany(val ids: List<Long>) : Screen
    data object RepairStatuses : Screen
    data object Fiscal : Screen
    data object FiscalEmitter : Screen
    data object FiscalCert : Screen
    data object FiscalDgii : Screen
    /** El asistente de certificación abierto en un paso. */
    data class FiscalDgiiStep(val n: Int) : Screen
    data object FiscalSequences : Screen
    data object FiscalDocs : Screen
    /** Servicios que pide la DGII para recibir facturas (2.4b). */
    data object FiscalServices : Screen
    /** Facturas electrónicas recibidas de los suplidores (2.4b). */
    data object FiscalReceived : Screen
    data class FiscalReceivedDetail(val id: Long) : Screen
    /** Entrar mercancía desde la factura del suplidor (61). */
    data class EcfGoods(val id: Long) : Screen
    data class UserDetail(val id: Long) : Screen
    data class RepairDetail(val id: Long) : Screen
    /** Taller: piezas usadas por mes y la ganancia del taller. */
    data object WorkshopReport : Screen

    // Pantallas secundarias
    /** [weighed]: uno nuevo que ya viene "Por peso" con el siguiente número de báscula (desde "Enviar a la báscula"). */
    data class ProductForm(val id: Long? = null, val presetCode: String? = null, val key: Long = 0, val copyOf: Long? = null, val weighed: Boolean = false) : Screen
    data object Inventory : Screen
    data object Activity : Screen
    data class MergeProducts(val productId: Long) : Screen
    data object ImportProducts : Screen
    /** Escanear y crear: pasar el lector o la cámara por los productos y que salgan con nombre y foto (catálogo Vitrina). */
    data object ScanCreate : Screen
    data object ExportProducts : Screen
    /** Catálogo listo para tu negocio: las listas de su tipo de negocio y sus módulos ([preset] = una lista más, ya elegida). */
    data class LoadTemplate(val preset: String? = null) : Screen
    /** Poner precios a lo que se cargó de una plantilla (y a lo que está en 0). */
    data object SetPrices : Screen
    /** Editar en hoja (18-B): cambiar precios, costos y existencias de muchos productos como en Excel. */
    data object ProductSheet : Screen
    data object Purchases : Screen
    data class PurchaseDetail(val id: Long) : Screen
    data object StockCount : Screen
    data class StockCountDetail(val id: Long) : Screen
    data class Kardex(val productId: Long) : Screen
    data object ImeiSearch : Screen
    data class ProductUnits(val productId: Long) : Screen
    data class SaleReturn(val saleId: Long) : Screen
    /** Cambiar por otro producto (84): los vales de cambio (activos, usados y vencidos) y uno con su historial. */
    data object ChangeVouchers : Screen
    data class ChangeVoucherDetail(val code: String) : Screen
    data object Checkout : Screen
    data class SaleDetail(val id: Long) : Screen
    data object SalesHistory : Screen
    /** Centro de masajes: clientes con sesiones y paquetes. */
    data object Spa : Screen
    /** Ticket de una sesión usada. */
    data class SessionTicket(val id: Long) : Screen
    /** Agenda de citas del centro de masajes. */
    data object Agenda : Screen
    /** [copyOf]: una cita nueva con todo lo de esa cita ("Otra fecha…" al terminar una). */
    data class AppointmentForm(val id: Long? = null, val clientId: Long? = null, val packageId: Long? = null, val day: Long? = null, val copyOf: Long? = null) : Screen
    data class AppointmentDetail(val id: Long) : Screen
    /** Recordatorios de las citas de mañana. */
    data object AgendaReminders : Screen
    /** Tarjeta de regalo de un paquete. */
    data class GiftCard(val packageId: Long) : Screen
    /** "Prepara tu centro": servicios, cabinas, terapeutas y horario. */
    data object SpaSetup : Screen
    /** Tarjetas de regalo: lotes, imprimir y canjear. */
    data object GiftCards : Screen
    /** [id]: cambiar el diseño de ese lote. [from]: un lote nuevo igual a ese (mismos productos, precio y diseño). */
    data class GiftBatchForm(val id: Long? = null, val from: Long? = null) : Screen
    data class GiftBatchDetail(val id: Long) : Screen
    data class GiftRedeem(val code: String = "") : Screen
    /** Almacenes: existencias por lugar y mover mercancía. */
    data class Warehouses(val tab: Int = 0) : Screen
    data class MoveStock(val from: Long? = null, val to: Long? = null, val productId: Long? = null, val qty: Double? = null) : Screen
    /** Membresías del centro de masajes. */
    data object Memberships : Screen
    /** Inicio del centro de masajes (su espacio de trabajo). */
    data object SpaHome : Screen
    /** Inicio de la farmacia (su espacio de trabajo). */
    data object PharmaHome : Screen
    /** Farmacia: pantalla para los clientes (lo que se ve en la TV de la tienda). */
    data object PharmaTv : Screen
    /** Lavadero: inicio, tablero de turnos, turno nuevo o a editar, un turno, servicios y precios, bahías y lavadores. */
    data object WashHome : Screen
    data object WashBoard : Screen
    data class WashTicketForm(val id: Long? = null, val plate: String = "") : Screen
    data class WashTicketDetail(val id: Long) : Screen
    data object WashServices : Screen
    data object WashSetup : Screen
    /** Pantalla de turnos para la TV (a pantalla completa, sin menús). */
    data object WashTv : Screen
    /** Lavadores: lavados, comisiones, propinas y lo que hay que pagarle a cada uno. */
    data object WashWashers : Screen
    /** Vehículos que han venido (por placa) y la ficha de cada uno. */
    data object WashVehicles : Screen
    data class WashVehicle(val plate: String) : Screen
    /** Reportes del lavadero: por servicio, tipo de vehículo, hora y día. */
    data object WashReports : Screen
    /** Membresías y paquetes de lavados: los socios y los planes que se venden. */
    data object WashMembers : Screen
    data object WashPlans : Screen
    data object WashMembersReport : Screen
    /**
     * Reservas en línea de UN módulo ([kind]: WASH = Lavadero → Reservas en línea, SPA = Masajes → Reservas en línea):
     * su página, sus ajustes y solo sus reservas. Vacío = el del módulo que haya (lavadero primero).
     */
    data class Bookings(val kind: String = "") : Screen
    /** Reserva del mostrador (por teléfono o en persona). */
    data class BookingForm(val kind: String = "") : Screen
    /** Cuentas por pagar. */
    data object Payables : Screen
    /** Comprobante de compras (E41). */
    data object PurchaseEcf : Screen
    data class PayableDetail(val id: Long) : Screen
    data class PayableForm(val id: Long? = null) : Screen
    /** Por cobrar: ventas a crédito pendientes y deudas sin venta (del negocio y, para el dueño, las personales). */
    data object Receivables : Screen
    /** Agregar una deuda sin venta ([kind]: ANTES, PRESTAMO o PERSONAL), con su interés y su plan de pago. */
    data class DebtForm(val kind: String, val clientId: Long? = null) : Screen
    /** La ficha de una deuda sin venta: lo que falta, sus cuotas, abonos, acuerdo firmado y "⋯ Más". */
    data class DebtDetail(val id: Long) : Screen
    /** Fiados de equipos (88): el tablero del módulo. */
    data object Fiados : Screen
    /** Nuevo fiado en 4 pasos ([productId]: con ese equipo ya elegido). */
    data class FiadoNew(val productId: Long? = null) : Screen
    /** La ficha de un fiado: sus cuotas, cobrar, recordar, el contrato y el enlace de la página del cliente. */
    data class FiadoDetail(val id: Long) : Screen
    data object FiadoReports : Screen
    data object FiadoSettings : Screen
    /** Mejoras de fiados (90): la ruta de cobro de hoy (por cobrador). */
    data object FiadoRoute : Screen
    /** Configuración → WhatsApp automático (Meta WhatsApp Cloud API): conectar el número, las plantillas y su estado. */
    data object WhatsAppSettings : Screen
    /** Pagar el plan de la nube (2.8). */
    data object PayPlan : Screen
    /** Mi plan (1.70): plan, días, uso, lo que incluye y pagos. */
    data object MyPlan : Screen
    /** Cambiar de plan (maqueta aprobada, frame D): los planes de su tipo, el período, el detalle y pagar o programar. */
    data object ChangePlan : Screen
    /** Farmacia: lo que deben las ARS, reclamaciones y glosas (1.72). */
    data object Insurance : Screen
    /** Farmacia: lotes por vencer y vencidos (1.73). */
    data object Expiry : Screen
    /** Farmacia: libro de controlados y pedido sugerido (1.74). */
    data object ControlledBook : Screen
    data object Reorder : Screen
    /** Recetas y producción (77): lo producido hoy y "+ Producir" ([produce]: abre Producir con ese producto). */
    data class Production(val produce: Long? = null) : Screen
    data class InsurerClaims(val insurerId: Long) : Screen
    data class InsuranceClaimDetail(val claimId: Long) : Screen
    /** Una parte de Configuración (1.70): "impuestos", "ventas", "impresora"… */
    data class SettingsSection(val key: String) : Screen
    /** Recibo de un abono a crédito. */
    data class CreditReceipt(val number: Long) : Screen
    data class ClientForm(val id: Long? = null) : Screen
    data class ClientDetail(val id: Long) : Screen
    data object Suppliers : Screen
    /** Envases retornables (74): cascos y botellas en la tienda, en la calle, el camión del proveedor y el conteo. */
    data object Envases : Screen
    /** Pedidos a domicilio (77): el tablero (Nuevos, Preparando, En camino, Entregados hoy), el pedido nuevo y el detalle. */
    data object Deliveries : Screen
    data class DeliveryForm(val id: Long? = null) : Screen
    data class DeliveryDetail(val id: Long) : Screen
    /** Vitrina Pedidos (81): "Vender en la app" (el enlace, el horario, las zonas y las formas de pago). */
    data object ShopSettings : Screen
    /** Catálogo en línea: la página …/c/<enlace> con los productos (el enlace, el QR, qué se muestra y el color). */
    data object CatalogSettings : Screen
    data class SupplierForm(val id: Long? = null) : Screen
    data object Quotes : Screen
    data class QuoteEditor(val id: Long? = null, val clientId: Long? = null) : Screen
    data object Settings : Screen
    data object Reports : Screen
    /** Reportes para la DGII (606, IT-1, IR-17). */
    data object DgiiReports : Screen
    /** Cobros en línea: conectar Azul o CardNET y qué se cobra. */
    data object PayOnline : Screen
    data object ScaleLabels : Screen
    /** Ajustes → Báscula de esta caja: cómo está conectada, la marca y el peso en vivo. */
    data object ScaleDevice : Screen
    /** Inventario → Báscula: enviar los productos por peso a la báscula de etiquetas (archivo para MKPLU) y traerlos de ella. */
    data object ScaleSend : Screen
    data object Employees : Screen
    data object Accounting : Screen
    /** Cierre del año (68): un paso del año [year] ([part] 2 equipos, 3 préstamos y retiros, 5 balance, 6 declaración). */
    data class YearClose(val year: Int, val part: Int) : Screen
    data object EmployeeAdvances : Screen
    data object EmployeeVacations : Screen
    data class EmployeeAttendance(val id: Long) : Screen
    /** Recursos Humanos: Nuevo empleado ([id] null) o editar su ficha. */
    data class EmployeeForm(val id: Long? = null) : Screen
    /** Recursos Humanos: la ficha del empleado (Resumen, Pagos, Permisos, Documentos, Historial). */
    data class EmployeeFile(val id: Long, val tab: Int = 0) : Screen
    /** Modo ponchador (60): Configuración → Ponchador. */
    data object PonchadorSettings : Screen
    /** Modo ponchador (60): Recursos Humanos → Asistencia → Revisar fotos. */
    data object PunchPhotos : Screen
    /** Mis vacaciones y permisos: lo que pide el empleado desde su sesión. */
    data object MyLeave : Screen
    data class Severance(val id: Long) : Screen
    data object PaymentsReceived : Screen
    data class Dgii606(val year: Int, val month: Int) : Screen
    data object Categories : Screen
    /** Catálogo → Promociones (74): 3x2, combos, % a una categoría, la segunda a %, cupones y por horario. */
    data object Promotions : Screen
    /** Reportes → Promociones: lo que rebajó cada promoción (74). */
    data object PromoReport : Screen
    /** Nueva compra. Desde una factura recibida (2.4b) llega con el RNC, el NCF, la fecha y el ITBIS del suplidor. */
    data class StockEntry(
        val supplierId: Long? = null, val rnc: String = "", val ncf: String = "", val date: Long? = null, val tax: Long? = null, val note: String = "",
        /** Desde el pedido sugerido: los productos y cuántos (id a cantidad). */
        val items: Map<Long, Double> = emptyMap(),
        /** Un pedido por recibir (63): sus líneas (con la presentación y el último costo); al registrar la compra se quita. */
        val orderId: Long? = null,
        val orderLines: List<com.vitrinapos.data.OrderLine> = emptyList(),
        val orderNote: String = "",
        val orderAt: Long? = null,
    ) : Screen
    /**
     * Recibir mercancía contra el pedido con el escáner (74): el pedido por recibir [orderId] (null = sin pedido, de
     * [supplierId]); cada producto escaneado suma a lo que llegó y "Terminar" lo entra como compra.
     */
    data class ReceiveGoods(val orderId: Long? = null, val supplierId: Long? = null) : Screen
    /** Carnicería: recibir la carne (una compra en kilos), las piezas por despiezar y despiezar una pieza en sus cortes. */
    data object MeatIntake : Screen
    data object MeatPieces : Screen
    data class MeatBreakdown(val pieceId: Long) : Screen
    data object Cash : Screen
    /** Caja y bancos: la caja de cada equipo, los bancos, las tarjetas por depositar y las transferencias por confirmar. */
    data object Banks : Screen
    /** Una cuenta de Caja y bancos con sus movimientos. */
    data class BankAccount(val id: Long) : Screen
    /** Caja y bancos (Fase 2): "Tarjetas por depositar" y registrar el depósito del procesador (Azul). */
    data class CardDeposit(val id: Long) : Screen
    /** Cuadrar un banco con su estado de cuenta (Excel o CSV). */
    data class BankRecon(val id: Long) : Screen
    /** Flujo de dinero: cuánto entró y salió cada mes. */
    data object MoneyFlow : Screen
    data object StockMoves : Screen
    data object Network : Screen
    data object Branches : Screen
    data object Transfers : Screen
    data object NewTransfer : Screen
    data class BranchDetail(val id: Long) : Screen
    data object Users : Screen
    data object Labels : Screen
    data object LabelDesigner : Screen
    data object LabelPrinter : Screen
    data class Scanner(val mode: String) : Screen
    /** Visor de PDF de la app (2.6). */
    data class PdfViewer(val path: String, val title: String) : Screen
    /** Vender y cobrar en caja: el pedido que arma el vendedor en el celular (antes de enviarlo). */
    data object OrderNew : Screen
    /** "Enviado a caja": el número, el QR y el papelito del pedido ([uid]: así se encuentra también si se hizo sin conexión). */
    data class OrderSent(val uid: String) : Screen
    /** La caja: los pedidos por cobrar en vivo. */
    data object OrdersToCharge : Screen
    /** Un pedido por cobrar (en el celular, en su propia pantalla). */
    data class OrderDetail(val id: Long) : Screen
    /** Despacho: los pedidos pagados por entregar. */
    data object OrdersToDeliver : Screen
    /** Configuración → Cobrar en caja. */
    data object OrderSettings : Screen
    /** Configuración → Áreas del negocio (colmado y ferretería en el mismo local). */
    data object AreaSettings : Screen
    /** Configuración → Puntos para clientes (74). */
    data object LoyaltySettings : Screen
    /** Configuración → Venta al por mayor (85). */
    data object WholesaleSettings : Screen
    /** Configuración → Carnet de permisos (87). */
    data object StaffCardSettings : Screen
    /** Mi carnet (87): el código que cambia cada 30 segundos en el celular del encargado. */
    data object MiCarnet : Screen
    /** Reportes → Autorizaciones (87): quién autorizó qué, a quién y cómo. */
    data object Authorizations : Screen
}

val LocalAppState = staticCompositionLocalOf<AppState> { error("AppState no disponible") }

/** El aviso del primer "atrás" en una pestaña principal (el segundo sale de la app). */
const val EXIT_HINT = "Pulsa atrás otra vez para salir"

class AppState(val graph: AppGraph, val scope: CoroutineScope) {
    val platform: Platform get() = graph.platform
    val repo: Repository get() = graph.repo

    val settings: AppSettings
        @Composable get() = repo.settings.collectAsState().value

    // ---------- Actualizaciones ----------

    /** Versión nueva encontrada (null = no hay o no se ha buscado). */
    var update by mutableStateOf<com.vitrinapos.data.AppUpdate?>(null)
    var showUpdate by mutableStateOf(false)
    /** Progreso de la descarga (0..1); null cuando no se descarga. */
    var updateProgress by mutableStateOf<Float?>(null)
    var updateMessage by mutableStateOf<String?>(null)
    /** Ya bajó y sigue sin pasos: la ventana lo explica y la app se cierra para instalar (ver Platform.updateHandoff). */
    var updateHandoff by mutableStateOf<com.vitrinapos.platform.UpdateHandoff?>(null)
    var checkingUpdate by mutableStateOf(false)
    val canSelfUpdate: Boolean get() = platform.updateExtension.isNotBlank()

    /** Busca una versión nueva. [manual]: la pidió la persona (avisa también si ya está al día). */
    fun checkForUpdates(manual: Boolean) {
        if (!canSelfUpdate || checkingUpdate) return
        checkingUpdate = true
        scope.launch {
            val found = runCatching { kotlinx.coroutines.withContext(platform.io) { com.vitrinapos.data.Updater.check(platform.updateExtension) } }
            checkingUpdate = false
            repo.metaPut("update.lastCheck", com.vitrinapos.data.Time.now().toString())
            found.onFailure { if (manual) toast("No se pudo buscar: revisa la conexión a internet") }
            val u = found.getOrNull()
            update = u
            when {
                u == null -> if (manual && found.isSuccess) toast("Tienes la versión más reciente (${AppInfo.VERSION})")
                manual || u.important || repo.metaGet("update.dismissed") != u.version -> { updateMessage = null; showUpdate = true }
            }
        }
    }

    /** Busca sola al abrir la app, como mucho cada 6 horas. */
    fun autoCheckUpdates() {
        if (System.getProperty("vitrina.noUpdates") != null) return
        val last = repo.metaGet("update.lastCheck")?.toLongOrNull() ?: 0
        if (com.vitrinapos.data.Time.now() - last > 6 * 3_600_000L) checkForUpdates(manual = false)
    }

    fun dismissUpdate() {
        update?.let { repo.metaPut("update.dismissed", it.version) }
        showUpdate = false
    }

    /** Descarga e instala la versión nueva. */
    fun installUpdate() {
        val u = update ?: return
        if (updateProgress != null) return
        updateMessage = null
        updateHandoff = null
        updateProgress = 0f
        scope.launch {
            val r = runCatching {
                val file = kotlinx.coroutines.withContext(platform.io) {
                    com.vitrinapos.data.Updater.download(u, platform.updateDir) { p -> scope.launch { updateProgress = p } }
                }
                repo.checkpoint()
                val h = platform.updateHandoff(file, u.version)
                when {
                    h == null -> platform.installUpdate(file)
                    h.needsConfirm -> { updateHandoff = h; null }
                    else -> {
                        // Se lee el aviso ("Instalando… se abre sola") un momento y la app se cierra para instalar.
                        updateHandoff = h
                        kotlinx.coroutines.delay(1_800)
                        kotlinx.coroutines.withContext(platform.io) { h.go() }?.also { updateHandoff = null }
                    }
                }
            }
            updateProgress = null
            r.onSuccess { msg -> updateMessage = msg }.onFailure { updateHandoff = null; updateMessage = it.message ?: "No se pudo descargar la actualización" }
        }
    }

    /** "Seguir" (la Mac que no deja reemplazarla sola): la app se cierra y se abre la ventana para arrastrarla. */
    fun continueUpdateHandoff() {
        val h = updateHandoff ?: return
        scope.launch {
            val msg = runCatching { kotlinx.coroutines.withContext(platform.io) { h.go() } }.getOrElse { it.message ?: "No se pudo seguir" }
            if (msg != null) { updateHandoff = null; updateMessage = msg }
        }
    }

    /** Al abrir: cómo fue la última actualización sin pasos ("✅ Vitrina POS se actualizó a la …"), una sola vez. */
    fun showUpdateOutcome() {
        val o = platform.takeUpdateOutcome() ?: return
        if (o.updated) toast(o.message) else toastError(o.message)
    }

    // ---------- Versión mínima obligatoria ----------

    /** La versión mínima que pide la nube (o la última que se supo, guardada en el equipo). */
    var minVersion by mutableStateOf<com.vitrinapos.net.MinVersionInfo?>(null)
    /** La nube ya no dejó cobrar con esta versión (su mensaje). */
    var cloudBlocked by mutableStateOf<String?>(null)
    /** El aviso "Actualiza Vitrina POS" (antes de la fecha). */
    var minVersionNotice by mutableStateOf(false)
    /** Eligió "Solo ver (sin cobrar)": puede navegar, pero no cobrar ni guardar (hasta cerrar la app). */
    var viewOnly by mutableStateOf(false)
    /** La hora con la que se revisa la fecha (se pone al día cada minuto con la app abierta). */
    var versionClock by mutableStateOf(com.vitrinapos.data.Time.now())

    val versionGate: com.vitrinapos.data.MinVersion.Gate
        get() = if (cloudBlocked != null) com.vitrinapos.data.MinVersion.Gate.BLOCKED
        else com.vitrinapos.data.MinVersion.gate(minVersion, AppInfo.VERSION, versionClock)

    /** La versión a la que se actualiza (para el botón). */
    val latestVersion: String? get() = update?.version ?: minVersion?.latest ?: minVersion?.minVersion

    /**
     * Revisa la versión mínima: desde la fecha, esta versión no cobra ni guarda (también sin internet);
     * antes, el aviso sale como mucho una vez al día.
     */
    fun applyVersionGate() {
        val g = versionGate
        repo.mustUpdate = if (g == com.vitrinapos.data.MinVersion.Gate.BLOCKED) cloudBlocked ?: com.vitrinapos.data.MinVersion.blockedText() else null
        if (g != com.vitrinapos.data.MinVersion.Gate.BLOCKED) viewOnly = false
        if (g == com.vitrinapos.data.MinVersion.Gate.WARN) {
            val today = com.vitrinapos.data.Time.date(com.vitrinapos.data.Time.now())
            if (repo.metaGet("minver.aviso") != today) { repo.metaPut("minver.aviso", today); minVersionNotice = true }
        } else minVersionNotice = false
    }

    /** "Actualizar ahora": abre el actualizador de la app (o busca la versión nueva). */
    fun updateNow() {
        minVersionNotice = false
        when {
            update != null -> { updateMessage = null; showUpdate = true }
            canSelfUpdate -> checkForUpdates(manual = true)
            !platform.openUrl(com.vitrinapos.data.Updater.downloadPage(platform.updateExtension)) -> toast("Descarga la versión nueva desde la página de Vitrina POS")
        }
    }

    /**
     * Dónde preguntan la versión mínima los equipos sin nube (la página pública de Vitrina POS). null = no se pregunta
     * (en las pruebas, salvo que la prueba ponga la suya).
     */
    var publicMinVersionBase: String? = if (System.getProperty("vitrina.noUpdates") != null) null else graph.cloudUrl

    /**
     * Versión mínima sin nube: el equipo no está en la nube (solo, principal o conectado a un principal). Usa lo guardado
     * enseguida y, con internet, pregunta al abrir y cada pocas horas. Las reglas son las mismas que en la nube: aviso
     * antes de la fecha y, desde la fecha, se puede ver pero no cobrar ni guardar. Sin internet queda lo guardado; un
     * equipo que nunca preguntó trabaja normal.
     */
    suspend fun watchLocalMinVersion() {
        if (graph.inCloud) return
        // Lo guardado vale enseguida; si no hay nada guardado no se borra lo que ya se sabía (solo una respuesta de la página lo cambia).
        com.vitrinapos.data.LocalMinVersion.cached(repo)?.let { minVersion = it }
        applyVersionGate()
        while (true) {
            val base = publicMinVersionBase
            val r = repo
            if (base != null && com.vitrinapos.data.LocalMinVersion.due(r)) {
                val now = kotlinx.coroutines.withContext(platform.io) {
                    com.vitrinapos.data.LocalMinVersion.refresh(r) { com.vitrinapos.net.CloudClient.minVersion(base) }
                }
                if (graph.inCloud || r !== repo) return
                minVersion = now
                applyVersionGate()
            }
            kotlinx.coroutines.delay(15 * 60_000L)
        }
    }

    // ---------- Temporadas (diseños de fechas especiales) ----------

    /** Las temporadas que dio la nube (o las guardadas en el equipo): la puesta ahora viste el carrito de Vender. */
    var seasons by mutableStateOf<List<com.vitrinapos.data.SeasonInfo>>(emptyList())
    /** La hora con la que se revisa si la temporada está puesta (se pone al día cada minuto: se quita sola a su hora). */
    var seasonClock by mutableStateOf(com.vitrinapos.data.Time.now())
    /** Dónde se preguntan (la nube de Vitrina POS). null = no se pregunta (en las pruebas, salvo que pongan la suya). */
    var publicSeasonsBase: String? = if (System.getProperty("vitrina.noUpdates") != null) null else graph.cloudUrl

    /** La temporada del carrito ahora: puesta en la caja y con "Diseños de temporada en la caja" encendido. */
    fun cartSeason(s: AppSettings): com.vitrinapos.data.SeasonInfo? =
        if (!s.seasonDesigns) null else com.vitrinapos.data.Seasons.activeForPos(seasons, seasonClock)

    /** La carpeta de las imágenes de los adornos propios (en el equipo, no se comparten). */
    val seasonImagesDir: java.io.File get() = java.io.File(repo.imagesDir.parentFile, "temporadas").apply { mkdirs() }

    /**
     * Usa lo guardado enseguida y, con internet, pregunta al abrir y cada hora (equipos con o sin nube). Sin
     * internet vale lo guardado: la temporada se pone y se quita sola a su hora. También baja la imagen del adorno propio.
     */
    suspend fun watchSeasons() {
        val r0 = repo
        seasons = com.vitrinapos.data.LocalSeasons.cached(r0)
        // Al abrir la app se pregunta siempre (no espera a que pasen las horas desde la última vez): así una temporada
        // recién puesta en el panel se ve con solo cerrar y volver a abrir.
        var first = true
        while (true) {
            seasonClock = com.vitrinapos.data.Time.now()
            val base = publicSeasonsBase
            val r = repo
            if (r !== r0) return
            if (base != null && (first || com.vitrinapos.data.LocalSeasons.due(r))) {
                first = false
                val now = kotlinx.coroutines.withContext(platform.io) {
                    val list = com.vitrinapos.data.LocalSeasons.refresh(r) { com.vitrinapos.net.CloudClient.seasons(base) }
                    list.forEach { s ->
                        val f = com.vitrinapos.data.LocalSeasons.imageFile(seasonImagesDir, s) ?: return@forEach
                        if (!f.exists()) runCatching { com.vitrinapos.net.CloudClient.seasonImage(base, s.image) }.getOrNull()
                            ?.takeIf { it.size in 1..com.vitrinapos.data.Seasons.IMAGE_MAX }?.let { f.writeBytes(it) }
                    }
                    list
                }
                if (r !== repo) return
                seasons = now
            }
            kotlinx.coroutines.delay(60_000L)
        }
    }

    val settingsNow: AppSettings get() = repo.settings.value

    // ---------- Usuario actual y permisos ----------

    val user: com.vitrinapos.db.AppUser?
        @Composable get() = repo.currentUser.collectAsState().value

    /** Sin usuarios configurados todo está permitido; con usuarios, según el rol de quien entró. */
    fun can(p: com.vitrinapos.data.Permission): Boolean {
        // 1.87: lo de bancos, los pedidos y la nómina, además del permiso, lo tiene que traer el plan (en la nube).
        if (!planAllows(p)) return false
        if (com.vitrinapos.data.Hr.loginUsers(repo.users.value).isEmpty()) return true
        val cur = repo.currentUser.value ?: return false
        // Se usa la copia más reciente del usuario: si el administrador le cambia los permisos, aplican al momento.
        val u = repo.users.value.firstOrNull { it.id == cur.id } ?: cur
        if (u.active == 0L) return false
        return com.vitrinapos.data.can(u.role, p, u.permissions)
    }

    // ---------- Bloqueo por inactividad ----------

    /** Usuario cuya sesión se bloqueó por inactividad (vuelve a entrar con su PIN y conserva el carrito). */
    var lockedUserId by mutableStateOf<Long?>(null)

    /** Último toque o tecla. */
    @Volatile var lastActivity: Long = com.vitrinapos.data.Time.now()

    /** Bloquea la sesión: pide el PIN otra vez. */
    fun lockNow() {
        val u = repo.currentUser.value ?: return
        lockedUserId = u.id
        repo.currentUser.value = null
    }

    /** Farmacia: lotes vencidos o que vencen en 30 días (el número del menú). */
    var expiringLots by mutableStateOf(0)

    /** Mantiene al día el número de lotes por vencer mientras se trabaja en la farmacia. */
    suspend fun watchExpiringLots() {
        repo.lotsFlow().collect { lots ->
            expiringLots = lots.count { it.branchId == repo.branchId && it.qty > 0 && com.vitrinapos.data.Lots.daysLeft(it.expiresAt) <= com.vitrinapos.data.Lots.SOON_DAYS }
        }
    }

    /** En la nube: si el plan del negocio (o un extra) trae el módulo. Sin nube, o sin saberlo todavía, sí. */
    fun planHas(module: String): Boolean = graph.cloud?.plan?.value?.let { module in it.modules } ?: true

    /**
     * 1.87 · módulos que separan los planes: el que le falta al plan para abrir esta pantalla (null = se abre). La pantalla
     * sale con el candado ("Disponible en el plan …") en vez de esconderse, para que se sepa que existe y cómo tenerla.
     */
    fun planLock(screen: Screen): String? {
        val key = when (screen) {
            Screen.ScanCreate, is Screen.LoadTemplate, Screen.SetPrices -> com.vitrinapos.data.PlanModules.SCAN
            is Screen.BankAccount, is Screen.CardDeposit, is Screen.BankRecon, Screen.MoneyFlow -> com.vitrinapos.data.PlanModules.BANKS
            Screen.AreaSettings -> com.vitrinapos.data.PlanModules.AREAS
            Screen.OrderSettings, Screen.OrdersToCharge, Screen.OrdersToDeliver, Screen.OrderNew, is Screen.OrderSent, is Screen.OrderDetail -> com.vitrinapos.data.PlanModules.ORDERS
            Screen.ScaleDevice, Screen.ScaleSend -> com.vitrinapos.data.PlanModules.SCALE
            Screen.PonchadorSettings, Screen.PunchPhotos -> com.vitrinapos.data.PlanModules.PONCHADOR
            Screen.EmployeeAdvances, Screen.EmployeeVacations, Screen.MyLeave, is Screen.Severance -> com.vitrinapos.data.PlanModules.HR
            else -> null
        } ?: return null
        return key.takeIf { !planHas(it) }
    }

    /** Planes que se ofrecen (para decir en qué plan viene un módulo); se piden una vez al abrir un candado. */
    var offeredPlans by mutableStateOf<List<com.vitrinapos.net.PublicPlan>?>(null)

    /** "Negocio o Pro": los planes del mismo tipo que el del negocio que traen [module], del más barato al más caro. */
    fun plansWith(module: String): String {
        val mine = graph.cloud?.plan?.value?.plan
        val all = offeredPlans.orEmpty()
        val kind = all.firstOrNull { it.id == mine }?.kind ?: com.vitrinapos.ui.screens.planKindOf(settingsNow.businessType)
        val names = all.filter { it.kind == kind && module in it.modules && it.monthly > 0 }.sortedBy { it.monthly }.map { it.name }
        if (names.isNotEmpty()) return if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " o " + names.last()
        return com.vitrinapos.ui.screens.planFallback(module, kind)
    }

    /** Farmacia (lotes, vencimientos, controlados, equivalentes): encendida y, en la nube, incluida en el plan. */
    fun pharmaOn(s: AppSettings = settingsNow): Boolean = sees(com.vitrinapos.data.Feature.PHARMA, s)

    /** Seguros (ARS): encendido y, en la nube, incluido en el plan. */
    fun insuranceOn(s: AppSettings = settingsNow): Boolean = sees(com.vitrinapos.data.Feature.INSURANCE, s)

    /**
     * Regla única de qué ve cada tipo de negocio (ver FeaturesUi.kt): de qué tiene datos el negocio y si Fiados de equipos está
     * encendido, como estado (las pantallas que preguntan con [sees] se vuelven a dibujar cuando cambian).
     */
    var usedNow by mutableStateOf(repo.usedFeatures.value)
        private set
    var fiadosOnNow by mutableStateOf(repo.fiadoConf.value.on)
        private set
    init {
        scope.launch { repo.usedFeatures.collect { usedNow = it } }
        scope.launch { repo.fiadoConf.collect { fiadosOnNow = it.on } }
    }

    /**
     * Si el módulo de la pantalla está encendido en Configuración → Módulos y le corresponde al negocio (la regla única: un spa
     * no abre el taller aunque el interruptor haya quedado encendido; así tampoco por un atajo o un enlace directo).
     */
    fun moduleOn(screen: Screen): Boolean {
        // En la nube, además, el plan del negocio dice qué módulos tiene.
        graph.cloud?.plan?.value?.let { p ->
            val key = when (screen) {
                Screen.Taller, is Screen.RepairReceive, is Screen.RepairDetail, is Screen.RepairDeliver, is Screen.RepairDeliverMany, Screen.RepairStatuses, Screen.WorkshopReport -> "taller"
                // Fiados de equipos (88): hacer uno nuevo, con el módulo en el plan; lo que ya se fió se sigue viendo y cobrando.
                is Screen.FiadoNew -> com.vitrinapos.data.PlanModules.FIADOS
                Screen.Fiados, is Screen.FiadoDetail, Screen.FiadoReports, Screen.FiadoSettings, Screen.FiadoRoute -> if (repo.fiadosVersion.value > 0) null else com.vitrinapos.data.PlanModules.FIADOS
                Screen.Quotes, is Screen.QuoteEditor -> "cotizaciones"
                Screen.Labels, Screen.LabelDesigner, Screen.LabelPrinter -> "etiquetas"
                is Screen.ProductUnits, Screen.ImeiSearch -> "imei"
                // El pedido sugerido es de Inventario en todos los negocios (en la farmacia, además, una parte de su plan; ver abajo).
                Screen.Inventory, Screen.Transfers, Screen.NewTransfer, Screen.Purchases, is Screen.PurchaseDetail, is Screen.ReceiveGoods, Screen.StockCount, is Screen.StockCountDetail, is Screen.SaleReturn,
                Screen.Reorder, Screen.MeatIntake, Screen.MeatPieces, is Screen.MeatBreakdown, is Screen.Production -> "inventario"
                Screen.Activity -> "actividad"
                Screen.Spa, is Screen.SessionTicket, Screen.Agenda, is Screen.AppointmentForm, is Screen.AppointmentDetail, Screen.AgendaReminders, is Screen.GiftCard, Screen.SpaSetup, Screen.Memberships, Screen.SpaHome -> "spa"
                Screen.WashHome, Screen.WashBoard, is Screen.WashTicketForm, is Screen.WashTicketDetail, Screen.WashServices, Screen.WashSetup, Screen.WashTv, Screen.WashWashers,
                Screen.WashVehicles, is Screen.WashVehicle, Screen.WashReports, Screen.WashMembers, Screen.WashPlans, Screen.WashMembersReport -> "carwash"
                is Screen.Bookings -> if (bookingKindOf(screen.kind) == com.vitrinapos.data.BookingKind.WASH) "carwash" else "spa"
                is Screen.BookingForm -> if (bookingKindOf(screen.kind) == com.vitrinapos.data.BookingKind.WASH) "carwash" else "spa"
                Screen.Insurance, is Screen.InsurerClaims, is Screen.InsuranceClaimDetail -> "seguros"
                Screen.Expiry, Screen.ControlledBook, Screen.PharmaHome -> "farmacia"
                // La pantalla para clientes: con farmacia, en su módulo; en los demás negocios que venden, en todos (el candado del plan sale adentro).
                Screen.PharmaTv -> if (settingsNow.modPharma) "farmacia" else null
                Screen.Fiscal, Screen.FiscalEmitter, Screen.FiscalCert, Screen.FiscalDgii, is Screen.FiscalDgiiStep, Screen.PurchaseEcf, Screen.FiscalSequences,
                Screen.FiscalServices, Screen.FiscalReceived, is Screen.FiscalReceivedDetail, is Screen.EcfGoods -> "facturacion"
                else -> null
            }
            if (key != null && key !in p.modules) return false
            // Partes que separan los planes de cada tipo (Básico, el del medio, Pro).
            val part = when (screen) {
                // Los planes de farmacia lo separan (Básica sin él); en los demás tipos viene con Inventario.
                Screen.Reorder -> if (com.vitrinapos.ui.screens.planKindOf(settingsNow.businessType) == "PHARMACY") "pedido" else null
                is Screen.Bookings, is Screen.BookingForm -> "reservas"
                Screen.WashTv -> "pantalla"
                Screen.WashMembers, Screen.WashPlans, Screen.WashMembersReport, Screen.Memberships -> "membresias"
                else -> null
            }
            if (part != null && part !in p.modules) return false
        }
        val s = repo.settings.value
        return when (screen) {
            Screen.Taller, is Screen.RepairReceive, is Screen.RepairDetail, is Screen.RepairDeliver, is Screen.RepairDeliverMany, Screen.RepairStatuses, Screen.WorkshopReport -> sees(com.vitrinapos.data.Feature.TALLER, s)
            is Screen.FiadoNew -> repo.fiadoConf.value.on && offers(com.vitrinapos.data.Feature.FIADOS, s)
            Screen.Fiados, is Screen.FiadoDetail, Screen.FiadoReports, Screen.FiadoRoute -> sees(com.vitrinapos.data.Feature.FIADOS, s) || repo.fiadosVersion.value > 0
            Screen.FiadoSettings -> offers(com.vitrinapos.data.Feature.FIADOS, s)
            Screen.Quotes, is Screen.QuoteEditor -> sees(com.vitrinapos.data.Feature.QUOTES, s)
            Screen.Labels, Screen.LabelDesigner, Screen.LabelPrinter -> sees(com.vitrinapos.data.Feature.LABELS, s)
            is Screen.ProductUnits, Screen.ImeiSearch -> sees(com.vitrinapos.data.Feature.IMEI, s)
            Screen.Spa, is Screen.SessionTicket, Screen.Agenda, is Screen.AppointmentForm, is Screen.AppointmentDetail, Screen.AgendaReminders, is Screen.GiftCard, Screen.SpaSetup, Screen.Memberships, Screen.SpaHome -> sees(com.vitrinapos.data.Feature.SPA, s)
            Screen.WashHome, Screen.WashBoard, is Screen.WashTicketForm, is Screen.WashTicketDetail, Screen.WashServices, Screen.WashSetup, Screen.WashTv, Screen.WashWashers,
            Screen.WashVehicles, is Screen.WashVehicle, Screen.WashReports, Screen.WashMembers, Screen.WashPlans, Screen.WashMembersReport -> sees(com.vitrinapos.data.Feature.CARWASH, s)
            is Screen.Bookings -> com.vitrinapos.data.Bookings.moduleOn(s, bookingKindOf(screen.kind)) && sees(if (bookingKindOf(screen.kind) == com.vitrinapos.data.BookingKind.WASH) com.vitrinapos.data.Feature.CARWASH else com.vitrinapos.data.Feature.SPA, s)
            is Screen.BookingForm -> com.vitrinapos.data.Bookings.moduleOn(s, bookingKindOf(screen.kind)) && sees(if (bookingKindOf(screen.kind) == com.vitrinapos.data.BookingKind.WASH) com.vitrinapos.data.Feature.CARWASH else com.vitrinapos.data.Feature.SPA, s)
            Screen.Insurance, is Screen.InsurerClaims, is Screen.InsuranceClaimDetail -> sees(com.vitrinapos.data.Feature.INSURANCE, s)
            Screen.Expiry, Screen.ControlledBook, Screen.PharmaHome -> sees(com.vitrinapos.data.Feature.PHARMA, s)
            Screen.PharmaTv -> com.vitrinapos.data.CustomerTv.sellsProducts(s) && offers(com.vitrinapos.data.Feature.CUSTOMER_TV, s)
            Screen.Deliveries, is Screen.DeliveryForm, is Screen.DeliveryDetail -> sees(com.vitrinapos.data.Feature.DELIVERY, s)
            Screen.ShopSettings -> sees(com.vitrinapos.data.Feature.DELIVERY, s)
            // Lo que se enciende en su propia pantalla: se abre donde se le ofrece (un spa no ve Cobrar en caja ni las áreas).
            Screen.OrderSettings, Screen.OrderNew, is Screen.OrderSent, Screen.OrdersToCharge, Screen.OrdersToDeliver, is Screen.OrderDetail -> offers(com.vitrinapos.data.Feature.ORDERS, s)
            Screen.AreaSettings -> offers(com.vitrinapos.data.Feature.AREAS, s)
            Screen.WholesaleSettings -> offers(com.vitrinapos.data.Feature.WHOLESALE, s)
            Screen.LoyaltySettings -> offers(com.vitrinapos.data.Feature.LOYALTY, s)
            Screen.Envases -> sees(com.vitrinapos.data.Feature.ENVASES, s)
            Screen.Promotions, Screen.PromoReport -> sees(com.vitrinapos.data.Feature.PROMOS, s)
            Screen.ScaleLabels, Screen.ScaleDevice, Screen.ScaleSend -> scaleShown(s)
            Screen.WhatsAppSettings -> waTemplates(s).isNotEmpty()
            else -> true
        }
    }

    private fun planAllows(p: com.vitrinapos.data.Permission): Boolean = when (p) {
        com.vitrinapos.data.Permission.BANKS -> planHas(com.vitrinapos.data.PlanModules.BANKS)
        com.vitrinapos.data.Permission.ORDER_PREPARE, com.vitrinapos.data.Permission.ORDER_CHARGE, com.vitrinapos.data.Permission.ORDER_DELIVER ->
            planHas(com.vitrinapos.data.PlanModules.ORDERS)
        com.vitrinapos.data.Permission.HR_LEAVE, com.vitrinapos.data.Permission.HR_PAY -> planHas(com.vitrinapos.data.PlanModules.HR)
        else -> true
    }

    /** Si el usuario que entró puede abrir esta pantalla. */
    fun allows(screen: Screen): Boolean {
        if (!moduleOn(screen)) return false
        val needed = requiredPermission(screen)
        return needed.isEmpty() || needed.any { can(it) }
    }

    /** Se pidió "Cerrar sesión de la cuenta" (muestra el aviso). */
    var askCloseAccount by mutableStateOf(false)

    /** Después de cerrar la sesión de la cuenta: la app vuelve a empezar desde "Iniciar sesión". */
    /** Pantalla de la cuenta abierta desde la entrada (2.6: "Entrar con la cuenta de un negocio" en la pantalla de los PIN). */
    var cloudEntry by mutableStateOf<com.vitrinapos.ui.screens.CloudMode?>(null)

    /** Ventana "Cambiar de negocio" (2.6). */
    var askSwitchBusiness by mutableStateOf(false)

    fun signedOutReset() {
        clearCart()
        stack.clear()
        tab = Screen.Home
        lockedUserId = null
        unsaved = null
    }

    // ---------- Modo ponchador (60) ----------

    /** Este equipo está de ponchador (sin nadie que haya entrado): la pantalla de marcar tapa la app. */
    var kiosk by mutableStateOf(repo.settings.value.kioskOn)

    /** Entra al ponchador (ya encendido con el PIN de Recursos Humanos): sale quien estaba y queda la pantalla de marcar. */
    fun enterKiosk() {
        kiosk = true
        logout()
        scope.launch { runCatching { repo.updateSettings { it.copy(kioskOn = true) } } }
    }

    /** Sale del ponchador (con el PIN del administrador): vuelve a "¿Quién va a usar la app?". */
    fun leaveKiosk() {
        kiosk = false
        scope.launch { runCatching { repo.updateSettings { it.copy(kioskOn = false) } } }
    }

    /** "Cambiar de usuario": vuelve a "¿Quién va a usar la app?". La cuenta sigue iniciada. */
    fun logout() {
        graph.cloud?.logoutUser()
        lockedUserId = null
        clearCart()
        stack.clear()
        tab = Screen.Home
        repo.currentUser.value = null
    }

    // ---------- Navegación ----------

    var tab by mutableStateOf<Screen>(Screen.Home)
        private set
    val stack = mutableStateListOf<Screen>()
    val current: Screen get() = stack.lastOrNull() ?: tab

    init { com.vitrinapos.data.CrashLog.screen = { current::class.simpleName.orEmpty() } }

    // Las letras del nombre que caben en la etiqueta de la báscula (ajuste de este equipo): así se corta lo que se le manda.
    init { scope.launch { repo.settings.collect { com.vitrinapos.data.Txp.nameMax = it.scaleNameMax } } }

    fun open(s: Screen) { stack.add(s); exitArmed = false }

    /** La pantalla actual tiene cambios sin guardar: al volver se pregunta antes de perderlos. */
    var unsaved by mutableStateOf<Screen?>(null)
    var confirmLeave by mutableStateOf(false)

    /**
     * Volver un paso (la flecha de la pantalla y el botón "atrás"): cierra la pantalla de encima. Configuración abierta
     * desde el menú vuelve a la pestaña de donde se entró. Sin nada abierto encima, una pantalla que terminó su trabajo
     * vuelve al inicio (el botón "atrás" del teléfono solo llega aquí si hay un paso que dar: ver [backKey]).
     */
    fun back(): Boolean {
        if (stack.isNotEmpty() && unsaved == stack.last() && !confirmLeave) { confirmLeave = true; return true }
        confirmLeave = false
        if (stack.isNotEmpty()) { val s = stack.removeAt(stack.lastIndex); if (unsaved == s) unsaved = null; return true }
        // Una pantalla que no es principal (Ventas, Reportes, Clientes, Configuración…): vuelve a la principal de donde se entró.
        if (!isMainTab(tab)) { selectTab(settingsFrom ?: homeTab); return true }
        val home = homeTab
        if (tab != home) { selectTab(home); return true }
        return false
    }

    /**
     * De qué pantalla principal se entró a la que se ve ahora (Ventas, Reportes, Clientes, Configuración…, desde el menú o la
     * barra de abajo): "atrás" vuelve ahí. Si se pasa de una de esas a otra, se sigue recordando la principal del comienzo.
     */
    var settingsFrom by mutableStateOf<Screen?>(null)
        private set

    /**
     * Las pantallas principales (Inicio, Catálogo, Vender, Taller, Más y las de inicio de cada módulo): son pares, y en ellas
     * "atrás" pide salir. Todas las demás tienen su flecha arriba y "atrás" vuelve a la principal de donde se entró.
     */
    fun isMainTab(s: Screen): Boolean = s is Screen.Home || s is Screen.Catalog || s is Screen.Pos || s is Screen.Taller || s is Screen.More ||
        s is Screen.Fiados || s is Screen.OrdersToCharge || s is Screen.OrdersToDeliver ||
        s is Screen.WashHome || s is Screen.WashBoard || s is Screen.SpaHome || s is Screen.Agenda ||
        s is Screen.PharmaHome || s is Screen.Insurance || s is Screen.Expiry

    /** La pantalla de ahora tiene a dónde volver (su flecha arriba): una encima de otra, o una que no es principal. */
    val hasUpArrow: Boolean get() = stack.isNotEmpty() || !isMainTab(tab)

    /** Celular (pantalla angosta): ahí la flecha de arriba sale sola en las pantallas que no son principales. */
    var narrow by mutableStateOf(false)

    /** Hay un paso atrás que dar dentro de la app (una pantalla encima, un menú abierto o una pantalla que no es principal). */
    val canGoBack: Boolean get() = stack.isNotEmpty() || mainMenuOpen || moduleMenuOpen || !isMainTab(tab)

    /**
     * Ya se tocó "atrás" una vez en una pestaña principal: un segundo toque (antes de 2 segundos) sale de la app. Mientras
     * está así, el botón "atrás" del teléfono queda en manos del sistema (que cierra la app).
     */
    var exitArmed by mutableStateOf(false)

    /**
     * El botón "atrás" del teléfono: no repite cada paso que se dio. Cierra el menú abierto o la pantalla de encima, o
     * vuelve de Configuración a donde se estaba. En una pestaña principal (Inicio, Vender, Taller… son pares) no lleva a
     * otra: pide salir, con un aviso para tocar "atrás" otra vez (así nunca se sale por un toque sin querer).
     */
    fun backKey() {
        if (mainMenuOpen || moduleMenuOpen) { mainMenuOpen = false; moduleMenuOpen = false; return }
        if (canGoBack) { back(); return }
        exitArmed = true
        info(EXIT_HINT, 2_000)
    }

    /** La pestaña a la que se quería ir cuando se preguntó "Salir sin guardar" (desde el menú). */
    var leaveTo by mutableStateOf<Screen?>(null)

    fun selectTab(t: Screen) {
        // Con cambios sin guardar en una pantalla abierta, primero se pregunta (como al volver atrás).
        val open = unsaved
        if (open != null && open in stack && !confirmLeave) { leaveTo = t; confirmLeave = true; return }
        // Cambiar por otro producto: al salir de Vender con el cambio sin usar se pregunta qué hacer con él (nunca se pierde: ya es un vale).
        if (cartVoucher != null && t != Screen.Pos && (current == Screen.Pos || current == Screen.Checkout)) { voucherAsk = t; return }
        confirmLeave = false; leaveTo = null; exitArmed = false
        // Una pantalla que no es principal: se recuerda de qué principal se vino (para volver ahí con "atrás").
        if (isMainTab(t)) settingsFrom = null else if (isMainTab(tab)) settingsFrom = tab
        stack.clear(); unsaved = null; mainMenuOpen = false; moduleMenuOpen = false
        // Farmacia, lavadero y masajes trabajan siempre en su módulo: su inicio es el del módulo y no hay menú del programa.
        val closed = closedWorkspace()
        if (closed != null) { tab = if (t == Screen.Home) startOf(closed) else t; workspace = closed; return }
        tab = t; workspace = com.vitrinapos.ui.workspaceOf(t, workspace)
    }

    /** Entra al módulo del negocio sin cerrar lo que esté abierto (al arrancar o si cambia el plan). */
    fun enterClosedWorkspace() {
        val closed = closedWorkspace() ?: return
        workspace = closed
        if (tab == Screen.Home || !allows(tab)) tab = startOf(closed)
    }

    /**
     * Ya no es farmacia, lavadero ni masajes (cambió el plan, el tipo desde el panel o se apagó el módulo): vuelve al
     * programa completo. Si seguía dentro de ese módulo [before] (p. ej. en Vender de la farmacia), sale aunque la pantalla
     * siga existiendo; si estaba en otro módulo, sale solo si su pantalla ya no está.
     */
    fun leftClosedWorkspace(before: com.vitrinapos.ui.Workspace?) {
        val ws = workspace ?: return
        if (closedWorkspace() != null) return
        if (ws == before || !moduleOn(tab)) selectTab(Screen.Home)
    }

    /** La pestaña de inicio: la del módulo para farmacia, lavadero y masajes; si no, la general. */
    val homeTab: Screen get() = closedWorkspace()?.let { startOf(it) } ?: Screen.Home

    /** Inicio del módulo; si este usuario no puede verlo (p. ej. no vende), la primera opción del menú que sí puede abrir. */
    fun startOf(ws: com.vitrinapos.ui.Workspace): Screen =
        if (allows(ws.home)) ws.home
        else com.vitrinapos.ui.moduleItems(ws).firstNotNullOfOrNull { i -> i.screen?.takeIf { i.visible(this) && allows(it) } } ?: ws.home

    /**
     * Farmacia, lavadero y centro de masajes son negocios aparte: la app entera es su módulo (su menú y su inicio).
     * Null para los demás tipos, o si el módulo está apagado o el plan no lo trae.
     */
    fun closedWorkspace(s: AppSettings = settingsNow): com.vitrinapos.ui.Workspace? = when (s.businessType) {
        com.vitrinapos.data.BusinessType.PHARMACY.name -> com.vitrinapos.ui.Workspace.PHARMACY.takeIf { pharmaOn(s) }
        com.vitrinapos.data.BusinessType.CARWASH.name -> com.vitrinapos.ui.Workspace.CARWASH.takeIf { sees(com.vitrinapos.data.Feature.CARWASH, s) }
        com.vitrinapos.data.BusinessType.SPA.name -> com.vitrinapos.ui.Workspace.SPA.takeIf { sees(com.vitrinapos.data.Feature.SPA, s) }
        else -> null
    }

    /** Espacio de trabajo de un módulo (Lavadero, Masajes): su propio menú y el del programa escondido. */
    var workspace by mutableStateOf<com.vitrinapos.ui.Workspace?>(null)
    /** El menú del programa se ve encima (al llevar el mouse al borde o tocar ☰). */
    var mainMenuOpen by mutableStateOf(false)
    /** Celular: el menú del módulo abierto (desde "Menú" en la barra de abajo). */
    var moduleMenuOpen by mutableStateOf(false)
    /** El menú del programa queda fijo aunque se esté en un módulo (se guarda en este equipo). */
    var menuPinned by mutableStateOf(repo.metaGet("ui.menuPinned") == "1")
    /** Turnos del lavadero sin entregar hoy (el número en "Turnos"). */
    var washOpen by mutableStateOf(0)
    /** Mientras se está en el lavadero, mantiene al día los turnos abiertos (cambia de día a medianoche). */
    suspend fun watchWashOpen() = kotlinx.coroutines.coroutineScope {
        var day = ""
        var job: kotlinx.coroutines.Job? = null
        while (true) {
            val d = com.vitrinapos.data.Washes.day(com.vitrinapos.data.Time.now())
            if (d != day) {
                day = d; job?.cancel()
                job = launch { repo.washBoard(d).collect { l -> washOpen = l.count { it.status in com.vitrinapos.data.WashStatus.open } } }
            }
            kotlinx.coroutines.delay(60_000)
        }
    }
    fun pinMenu(on: Boolean) { menuPinned = on; mainMenuOpen = false; runCatching { repo.metaPut("ui.menuPinned", if (on) "1" else "0") } }

    /** Filtro inicial del catálogo cuando se llega desde otra pantalla (por ejemplo "low" = stock bajo). */
    var catalogPreset by mutableStateOf<String?>(null)
    /** "Prepara tu centro" se dejó para después (no se vuelve a abrir solo hasta reiniciar). */
    var spaSetupLater by mutableStateOf(false)

    /** Reemplaza la pantalla actual (por ejemplo, de cobro a detalle de venta). */
    fun replace(s: Screen) {
        unsaved = null
        if (stack.isNotEmpty()) stack[stack.lastIndex] = s else stack.add(s)
    }

    // ---------- Carrito ----------

    /** Ficha del producto: "Es el código del modelo" (no es un IMEI). "producto:código"; no vuelve a avisar mientras la app siga abierta. */
    val modelCodesOk = mutableStateListOf<String>()
    val cart = mutableStateListOf<CartLine>()
    var cartClient by mutableStateOf<Client?>(null)
    var cartDiscount by mutableStateOf(0L)
    var cartQuoteId by mutableStateOf<Long?>(null)
    /** Forma de pago con la que abre el cobro (por ejemplo, "Venderle a crédito" desde la ficha del cliente). */
    var cartPayMethod by mutableStateOf<String?>(null)
    /** Pago combinado con que abre el cobro (cada forma con su monto); vacío = empieza con efectivo y transferencia. */
    val cartPays = mutableStateListOf<com.vitrinapos.data.PayPart>()
    /** Tarjetas de regalo de monto con que se paga esta venta. */
    val cartGiftPays = mutableStateListOf<com.vitrinapos.data.GiftPay>()
    /** Cambiar por otro producto (84): el vale del cambio (o uno escaneado) que paga primero en esta venta. */
    var cartVoucher by mutableStateOf<com.vitrinapos.data.VoucherInCart?>(null)
    /** "¿No va a escoger ahora?" abierta: a dónde se iba al salir de Vender con el cambio sin usar (Vender = la ✕ del aviso). */
    var voucherAsk by mutableStateOf<Screen?>(null)
    /** Taller (85): "Milicen tiene 3 equipos en el taller" abierta al tocar Entregar (la orden que se iba a entregar). */
    var deliverAsk by mutableStateOf<Long?>(null)
    /** Vender: la orden del taller cuyo recibo se escaneó (la tarjeta rápida "Recibo del taller escaneado"; el carrito no se toca). */
    var scannedRepair by mutableStateOf<Long?>(null)
    /** Depósitos pagados en línea (ids de cobros) que se descuentan de esta venta. */
    val cartPrepaid = mutableStateListOf<Long>()
    /** Farmacia: lo que cubre el seguro en la venta del carrito (1.72). */
    var cartInsurance by mutableStateOf<com.vitrinapos.data.SaleInsurance?>(null)
    /** Farmacia: la receta de los controlados del carrito (1.74). */
    var cartRx by mutableStateOf<com.vitrinapos.data.ControlledRx?>(null)
    /** Envases retornables (74): los que trajo el cliente en esta venta (tipo de envase → cuántos). */
    val cartEnvBack = androidx.compose.runtime.mutableStateMapOf<Long, Int>()

    /** Cuántos artículos hay: lo pesado (o con decimales) cuenta como uno, no por sus libras. */
    val cartCount: Double get() = com.vitrinapos.data.HeldSales.itemCount(cart)

    /** Unidades del producto en el carrito (una funda de 300 cuenta 300). */
    fun qtyInCart(productId: Long): Double = cart.filter { it.productId == productId }.sumOf { it.units }

    /** Archivo de productos que se abre en Importar (por ejemplo, el que se compartió con la app). */
    var pendingImport by mutableStateOf<ByteArray?>(null)
    /** El nombre de ese archivo (para el PDF: "Inventario_marzo.pdf"). */
    var pendingImportName by mutableStateOf("")
    /** Importar desde "Pegar desde Excel" con este texto ya pegado (o "" para abrir la caja vacía). */
    var pendingPaste by mutableStateOf<String?>(null)
    /** Importar abre la guía "¿Vienes de otro programa?". */
    var pendingImportGuide by mutableStateOf(false)

    /** Catálogo Vitrina de mentira para las pruebas (sin él, el de la nube si el equipo está conectado). */
    var catalogApi: com.vitrinapos.data.CatalogApi? = null
    /** Escanear y crear: la sesión (guardada en el equipo) y lo que se hace con cada código. */
    val scanCreate by lazy { com.vitrinapos.data.ScanCreate(repo) { catalogApi ?: graph.cloud } }
    /** Escanear y crear abre con este código a la vista (de la sesión). */
    var scanOpen: String? = null
    /** Ya se vio el lector de códigos escribir en esta sesión de la app ("● Lector conectado"). */
    var wedgeSeen by mutableStateOf(false)

    /** Producto con presentaciones al que se le elige cómo venderlo (abre "Vender rápido"). */
    var packPicker by mutableStateOf<Long?>(null)
    /** Cantidad con que abre "Vender rápido" (con "20*" en el buscador); null = 1. */
    var packPickerQty by mutableStateOf<Double?>(null)

    /** "No conozco este código": el código escaneado en Vender que no es de ningún producto (abre la ventana para elegir cuál es). */
    var unknownCode by mutableStateOf<String?>(null)

    /**
     * ¿Se pregunta "¿Cuál de tus productos es?" para este código? No para lo que es de otra pantalla (tarjetas de regalo,
     * tickets del lavadero, reservas, membresías, recibos del taller y de ventas) ni para lo que no sirve como código.
     */
    fun canAskUnknownCode(code: String): Boolean {
        val c = code.trim()
        if (!com.vitrinapos.data.CodeLink.valid(c)) return false
        if (com.vitrinapos.data.GiftCards.looksLikeCode(c) || com.vitrinapos.data.Washes.looksLikeCode(c) || com.vitrinapos.data.Bookings.looksLikeCode(c) ||
            com.vitrinapos.data.WashMembers.codeIn(c) != null || com.vitrinapos.data.Orders.looksLikeCode(c) || com.vitrinapos.print.Ticket.parseSaleCode(c) != null) return false
        if (sees(com.vitrinapos.data.Feature.TALLER) && com.vitrinapos.data.parseRepairCode(c) != null) return false
        return true
    }

    /** "20*" en el buscador de Vender: el próximo producto que se escanee o se toque entra con esta cantidad. */
    var sellTimes by mutableStateOf<Int?>(null)
    /** Sube cada vez que se usa la cantidad de "20*" (Vender quita el "20*" del buscador). */
    var sellTimesUsed by mutableStateOf(0)

    /** La cantidad de "20*" para este producto (y deja de estar puesta). Null si no hay. */
    fun takeSellTimes(): Int? {
        val n = sellTimes ?: return null
        sellTimes = null; sellTimesUsed++
        return n
    }

    /**
     * Agrega [n] de un producto de una vez ("20*" y luego el producto). Lo que se pesa y lo que tiene presentaciones u
     * ofertas abre "Vender rápido" con [n] ya puesto; con IMEI se elige cada unidad. Las existencias y los permisos, como siempre.
     */
    fun addTimes(p: Product, n: Int): Boolean {
        if (areaBlocked(p.id)) return false
        if (p.serialized == 1L) { toast("Con IMEI se elige cada unidad: se agrega una por una"); return addToCart(p) }
        if (com.vitrinapos.data.Scale.isWeight(p.unit) || com.vitrinapos.data.Packs.of(p).isNotEmpty()) {
            packPickerQty = n.toDouble(); packPicker = p.id
            return true
        }
        if (!addToCart(p, n.toDouble())) return false
        added("Agregado: $n × ${p.fullName}")
        return true
    }

    // ---------- Báscula conectada a la caja (1.69) ----------

    /** La báscula de este equipo (abre el puerto solo mientras se usa). */
    val liveScale by lazy { LiveScaleService(platform, scope) }

    /** Producto que se está pesando (abre la ventana de pesar). */
    var weighing by mutableStateOf<Long?>(null)

    /** Con la báscula conectada encendida, un producto por libra/kilo/onza se pesa en vez de sumar 1. */
    fun weighsLive(p: Product): Boolean = scaleLiveOn() && p.serialized != 1L && com.vitrinapos.data.Scale.isWeight(p.unit)

    /** La báscula conectada de este equipo está encendida y el plan la trae (1.87: módulo bascula). */
    /** Carnicería: "Recibir carne" y "Despiezar" en Inventario y Compras (ver [com.vitrinapos.data.Butcher.shown]). */
    fun meatShown(s: com.vitrinapos.data.AppSettings = settingsNow): Boolean =
        com.vitrinapos.data.Butcher.shown(scaleShown(s), repo.products.value, repo.areas.value.filter { it.active == 1L }.map { it.name })

    fun scaleLiveOn(s: com.vitrinapos.data.AppSettings = settingsNow): Boolean = s.liveScaleOn && planHas(com.vitrinapos.data.PlanModules.SCALE)

    /**
     * La báscula se ofrece en este negocio: si su tipo vende por peso, si ya la usa (productos por peso o una báscula
     * configurada) o si el panel la activó como módulo extra. Una farmacia o una tienda de celulares no ve sus opciones
     * (se registre así o cambie de tipo después), salvo que se la activen desde el panel.
     */
    fun scaleShown(s: com.vitrinapos.data.AppSettings = settingsNow): Boolean = offers(com.vitrinapos.data.Feature.SCALE, s)

    private var categoriesCleaned = false

    /**
     * Categorías repetidas y vacías (1.90: quedaban dos "20" sin productos): las quita, una vez por sesión, quien puede
     * borrar registros. Cada una va con su operación de borrar de siempre, que al aplicarse revisa otra vez que siga vacía
     * y que quede otra con el mismo nombre. Un equipo conectado a un principal no lo hace: lo hace el principal.
     */
    suspend fun cleanDuplicateCategories(): Int {
        if (categoriesCleaned || graph.client != null || !can(com.vitrinapos.data.Permission.DELETE_RECORDS)) return 0
        categoriesCleaned = true
        return runCatching { repo.removeEmptyDuplicateCategories() }.getOrDefault(0)
    }

    /** Los módulos extra que el panel le sumó al plan del negocio (null = sin nube o sin saberlo todavía). */
    fun planExtras(): List<String>? = graph.cloud?.plan?.value?.extras

    /** Si la fila del módulo sale en Configuración → Módulos (solo lo del negocio; ver [com.vitrinapos.data.ModuleVisibility]). */
    fun moduleShown(m: com.vitrinapos.data.ModuleRow, s: com.vitrinapos.data.AppSettings = settingsNow): Boolean = offers(m.feature, s)

    /** Unidad de los productos que se venden por peso (para el ticket: "1.250 lb x 320.00/lb"). */
    fun weightUnits(): Map<Long, String> =
        repo.products.value.filter { com.vitrinapos.data.Scale.isWeight(it.unit) }.associate { it.id to com.vitrinapos.data.Scale.norm(it.unit) }

    /** La franja del peso arriba en Vender (báscula encendida y "Mostrar el peso en la pantalla de cobrar"). */
    fun scaleBarOn(s: com.vitrinapos.data.AppSettings = settingsNow): Boolean = scaleLiveOn(s) && s.liveScaleBar

    /** El último peso quieto que ya se agregó (la cuenta de la báscula): el mismo peso no entra dos veces seguidas. */
    var usedSettle by mutableStateOf(-1)

    /** Cuánto espera la ventana de pesar con el peso quieto antes de agregarlo sola (para que se vea). */
    var weighAutoMs = 700L

    /** Peso escrito a mano con "Escribir peso" (F7), en la unidad de la báscula: entra con el próximo producto que se toque. */
    var typedWeight by mutableStateOf<Double?>(null)

    /** Se está escribiendo un peso a mano (ventana de F8). */
    var typingWeight by mutableStateOf(false)

    /** Lo último que escribió la báscula de teclado (para quitarlo del buscador si cayó ahí). */
    var scaleTyped by mutableStateOf<Pair<String, Long>?>(null)

    /** Lo que se cobraría de [p] con lo que marca ahora la báscula (null si no está dando el peso). */
    fun weighCalc(p: Product, ui: LiveScaleService.Ui = liveScale.state.value): com.vitrinapos.data.Weigh.Calc? {
        val r = ui.zeroed?.takeIf { ui.live } ?: return null
        val s = settingsNow
        return com.vitrinapos.data.Weigh.calc(r, p.unit, ui.tare, p.weighTare, s.liveScaleTare, s.liveScaleUnit)
    }

    /**
     * Tocar un pesable o escanear su código con la franja del peso a la vista: entra con el peso de la báscula si está
     * quieto, es nuevo y llega al mínimo del producto. true = ya se agregó (o se avisó por qué no); false = abrir la ventana.
     */
    fun weighNow(p: Product): Boolean {
        val s = settingsNow
        if (!scaleBarOn(s)) return false
        typedWeight?.let { w ->
            val wt = com.vitrinapos.data.Scale.round3(com.vitrinapos.data.Scale.convert(w, s.liveScaleUnit, p.unit))
            if (p.weighMin > 0 && wt + 1e-9 < p.weighMin) return false
            if (addWeighed(p, wt, fromScale = false)) typedWeight = null
            return true
        }
        val ui = liveScale.state.value
        if (!ui.live || ui.settle == usedSettle) return false
        val c = weighCalc(p, ui) ?: return false
        val v = com.vitrinapos.data.Weigh.verdict(c, p.weighMin)
        if (v !is com.vitrinapos.data.Weigh.Verdict.Ok) return false
        if (addWeighed(p, v.weight, fromScale = true)) usedSettle = ui.settle
        return true
    }

    /** Teclas de la franja en la computadora: F9 Tara, F10 Cero, F8 Escribir peso. true si se usó la tecla. */
    fun scaleKey(n: Int): Boolean {
        if (!scaleBarOn()) return false
        when (n) {
            9 -> toast(liveScale.tareNow())
            10 -> toast(liveScale.zeroNow())
            // F8 es "En espera": escribir el peso pasó a F7.
            7 -> { if (weighing == null) typingWeight = true else return false }
            else -> return false
        }
        return true
    }

    /** Agrega lo que se pesó: una línea propia con ese peso (no se junta con otras ni se cambia a mano sin permiso). */
    fun addWeighed(p: Product, weight: Double, fromScale: Boolean): Boolean {
        lastActivity = com.vitrinapos.data.Time.now()
        if (areaBlocked(p.id)) return false
        val w = com.vitrinapos.data.Scale.round3(weight)
        if (w <= 0) { toast("Pon el producto en la báscula"); return false }
        val limit = stockLimit(p.id)
        if (limit != null && qtyInCart(p.id) + w > limit + 1e-9) { toastError(stockMessage(p.name, limit)); return false }
        val line = CartLine.of(p, w).let { if (fromScale) it.copy(scale = "peso:" + com.vitrinapos.data.Time.now() + ":" + cart.size) else it }
        cart.add(line)
        toast("⚖ ${p.name} · ${com.vitrinapos.data.Scale.fmt3(w)} ${p.unit} agregado")
        return true
    }

    /** Toque en un producto de Vender: si tiene presentaciones se elige cuál; si no, se agrega una unidad. */
    fun tapProduct(p: Product) {
        if (areaBlocked(p.id)) return
        takeSellTimes()?.let { addTimes(p, it); return }
        if (weighsLive(p)) { if (!weighNow(p)) weighing = p.id; return }
        if (p.packs.isNotEmpty() && com.vitrinapos.data.Packs.presentations(p).isNotEmpty() && p.serialized != 1L) packPicker = p.id else addToCart(p)
    }

    /** Líneas sueltas del producto (por unidad al precio normal, o una oferta o presentación que puso el carrito). */
    private fun CartLine.isLoose(p: Product) = productId == p.id && serials.isEmpty() && giftCode.isEmpty() && scale.isEmpty() && (deal || (packQty == 1.0 && basePrice == p.sellPrice))

    /**
     * Ofertas y presentaciones: junta las unidades sueltas del producto y las vuelve a repartir en la forma más barata
     * para el cliente (7 mentas = 2 × 3 por 5 + 1; 103 mentas = 1 funda + 3 por 5). [units] = el nuevo total de sueltas.
     * La funda que se eligió o se escaneó queda como está.
     */
    private fun regroup(p: Product, units: Double) {
        val packs = com.vitrinapos.data.Packs.of(p)
        val at = cart.indexOfFirst { it.isLoose(p) }.let { if (it < 0) cart.size else it }
        cart.removeAll { it.isLoose(p) }
        if (units <= 1e-9) return
        val sym = settingsNow.currencySymbol
        val (split, loose) = com.vitrinapos.data.Packs.bestSplit(units, p.sellPrice, packs)
        val lines = split.map { (k, n) -> CartLine.ofPack(p, k, n.toDouble(), sym, auto = true) } + (if (loose > 1e-9) listOf(CartLine.of(p, loose)) else emptyList())
        cart.addAll(at.coerceAtMost(cart.size), lines)
    }

    private fun splitsLoose(p: Product) = com.vitrinapos.data.Packs.autoSplits(p)

    private fun looseUnits(p: Product) = cart.filter { it.isLoose(p) }.sumOf { it.units }

    // ---------- Báscula (etiquetas de peso variable) ----------

    /** Etiqueta que ya estaba en la venta: se pregunta si es otro paquete igual. */
    var scaleDup by mutableStateOf<CartLine?>(null)
    /** Etiqueta que no cuadra (sin producto, dañada…): se avisa en una ventana. */
    var scaleProblem by mutableStateOf<String?>(null)

    /** Etiqueta de un producto que cuenta existencia y no tiene: se explica qué hacer (y el administrador puede permitirlo). */
    var scaleNoStock by mutableStateOf<CartLine?>(null)

    /**
     * Si [code] es una etiqueta de báscula, la agrega (o avisa qué no cuadra) y devuelve true.
     * false = no es de báscula: se busca como código normal. [exact]: el producto con ese código exacto (la etiqueta va
     * primero si ese producto se pesa).
     */
    fun addScaleCode(code: String, products: List<Product>, exact: Product? = null): Boolean {
        val s = settingsNow
        return when (val r = com.vitrinapos.data.Scale.readScan(code, s, products, exact)) {
            com.vitrinapos.data.Scale.Read.NotScale -> false
            is com.vitrinapos.data.Scale.Read.Bad -> { platform.scanFeedback(false); scaleProblem = r.message; true }
            // Se cobra con el precio de Vitrina; si la báscula tiene un precio viejo, se avisa (con "Actualizar").
            is com.vitrinapos.data.Scale.Read.Ok -> { if (addScaleLine(r.line)) scaleOldPriceAlert(r); true }
        }
    }

    /** Agrega la línea de una etiqueta. Con [again], aunque esa misma etiqueta ya esté en la venta. */
    fun addScaleLine(line: CartLine, again: Boolean = false): Boolean {
        lastActivity = com.vitrinapos.data.Time.now()
        if (areaBlocked(line.productId)) return false
        if (!again && cart.any { it.scale == line.scale }) { scaleDup = line; return false }
        val limit = stockLimit(line.productId)
        val pid = line.productId
        if (limit != null && pid != null && qtyInCart(pid) + line.units > limit + 1e-9) {
            // Igual que cualquier producto (permiso "Vender sin existencias"), pero con la explicación en una ventana: al
            // escanear no se mira la pantalla y un aviso que se va solo se pierde.
            platform.scanFeedback(false); scaleNoStock = line; return false
        }
        cart.add(line)
        platform.scanFeedback(true)
        toast("⚖ " + line.name.substringBefore(" · ") + " · " + com.vitrinapos.data.Scale.fmt3(line.units) + " " + (repo.products.value.firstOrNull { it.id == line.productId }?.unit ?: "lb") + " agregado")
        return true
    }

    /** Quien está vendiendo es el administrador (o la tienda no tiene usuarios): puede permitir vender sin existencias. */
    val sellerIsAdmin: Boolean get() =
        com.vitrinapos.data.Hr.loginUsers(repo.users.value).isEmpty() || repo.currentUser.value?.role == com.vitrinapos.data.Roles.ADMIN

    /** Por qué no se puede llevar más de un producto y qué hacer ("…: no hay existencias. Para venderlo igual…"). */
    fun noStockHelp(): String = when {
        sellerIsAdmin && can(com.vitrinapos.data.Permission.SETTINGS) ->
            "Para venderlo igual, enciende \"El administrador puede vender sin existencias\" (Configuración → Ventas), o entra la mercancía. También puedes quitarle el control de existencia en su ficha."
        else -> "Para venderlo, pide al administrador que entre la mercancía o que te dé el permiso \"Vender sin existencias\"."
    }

    /** Agrega [count] de una presentación (funda, caja…) sin pasar del stock. */
    fun addPack(p: Product, k: com.vitrinapos.data.Pack, count: Double = 1.0): Boolean {
        lastActivity = com.vitrinapos.data.Time.now()
        if (areaBlocked(p.id)) return false
        if (k.deal) return addToCart(p, k.qty * count)
        val limit = stockLimit(p.id)
        if (limit != null && qtyInCart(p.id) + k.qty * count > limit + 1e-9) { toastError(stockMessage(p.name, limit)); return false }
        val i = cart.indexOfFirst { it.productId == p.id && !it.deal && it.packQty == k.qty && it.basePrice == k.price && it.scale.isEmpty() }
        if (i >= 0) cart[i] = cart[i].copy(qty = cart[i].qty + count) else cart.add(CartLine.ofPack(p, k, count, settingsNow.currencySymbol))
        return true
    }

    /** Quien vende puede pasar del stock (permiso "Vender sin existencias"). */
    val canSellNoStock: Boolean get() {
        // Nunca por defecto: el administrador (o la tienda sin usuarios) solo si Configuración lo permite;
        // los demás, con el permiso que les dé el administrador.
        val noUsers = com.vitrinapos.data.Hr.loginUsers(repo.users.value).isEmpty()
        val admin = repo.currentUser.value?.role == com.vitrinapos.data.Roles.ADMIN
        if (noUsers || admin) return repo.settings.value.adminNoStock && can(com.vitrinapos.data.Permission.SELL_NO_STOCK)
        return can(com.vitrinapos.data.Permission.SELL_NO_STOCK)
    }

    /** Cantidad máxima que se puede llevar de un producto (null = sin límite). Lo apartado en pedidos por cobrar no cuenta. */
    fun stockLimit(productId: Long?): Double? {
        if (productId == null || canSellNoStock) return null
        val p = repo.products.value.firstOrNull { it.id == productId } ?: return null
        val held = if (settingsNow.ordersOn || repo.openOrders.value.isNotEmpty()) reserved()[productId] ?: 0.0 else 0.0
        return if (p.trackStock == 1L) (p.stock - held).coerceAtLeast(0.0) else null
    }

    private fun stockMessage(name: String, limit: Double) =
        (if (limit <= 0) "$name: no hay existencias" else "$name: solo hay ${limit.fmtQty()}") +
            if (sellerIsAdmin) ". Para venderlo igual: Configuración → Ventas" else ". Pide el permiso \"Vender sin existencias\""

    /** Producto con IMEI al que hay que elegirle la unidad (abre el selector). */
    var unitPicker by mutableStateOf<Long?>(null)

    /** Grupo de variantes que se está eligiendo (abre el selector). */
    var variantPicker by mutableStateOf<String?>(null)

    /** Agrega una unidad con su IMEI. Devuelve false si no se pudo. */
    fun addUnit(p: Product, serial: String): Boolean {
        lastActivity = com.vitrinapos.data.Time.now()
        if (areaBlocked(p.id)) return false
        val sn = serial.trim().uppercase()
        if (cart.any { sn in it.serials }) { toast("El IMEI $sn ya está en la venta"); return false }
        val u = repo.availableUnits.value.firstOrNull { it.serial == sn }
        if (u == null || u.productId != p.id) { toast("El IMEI $sn no está en existencia"); return false }
        val i = cart.indexOfFirst { it.productId == p.id && it.basePrice == p.sellPrice }
        if (i >= 0) cart[i] = cart[i].copy(qty = cart[i].qty + 1, serials = cart[i].serials + sn)
        else cart.add(CartLine.of(p, 1.0, listOf(sn)))
        return true
    }

    /**
     * Servicio con "Precio y costo al vender" que se está agregando (abre la ventana de cuánto se cobra y cuánto costó).
     * No pide el permiso "Cambiar precios al vender": el precio se escribe cada vez.
     */
    var askPricePicker by mutableStateOf<Long?>(null)

    /** Agrega el servicio con lo que se escribió en la ventana: siempre una línea nueva (con su detalle). */
    fun addAskPriced(p: Product, price: Long, cost: Long, detail: String): Boolean {
        lastActivity = com.vitrinapos.data.Time.now()
        if (areaBlocked(p.id)) return false
        cart.add(com.vitrinapos.data.AskPrices.line(p, price, cost, detail))
        return true
    }

    /** Agrega al carrito sin pasar del stock. Devuelve false si no se pudo. */
    fun addToCart(p: Product, qty: Double = 1.0): Boolean {
        lastActivity = com.vitrinapos.data.Time.now()
        if (areaBlocked(p.id)) return false
        // Precio y costo al vender: primero se pregunta cuánto se cobra y cuánto costó.
        if (p.askPrice == 1L && p.isService == 1L) { askPricePicker = p.id; return false }
        // Con IMEI se elige la unidad exacta.
        if (p.serialized == 1L) { unitPicker = p.id; return false }
        val limit = stockLimit(p.id)
        if (limit != null && qtyInCart(p.id) + qty > limit + 1e-9) { toastError(stockMessage(p.name, limit)); return false }
        if (splitsLoose(p)) { regroup(p, looseUnits(p) + qty); return true }
        val i = cart.indexOfFirst { it.productId == p.id && it.basePrice == p.sellPrice && it.packQty == 1.0 && it.scale.isEmpty() }
        val newQty = (if (i >= 0) cart[i].qty else 0.0) + qty
        if (i >= 0) cart[i] = cart[i].copy(qty = newQty) else cart.add(CartLine.of(p, qty))
        return true
    }

    fun setLineQty(index: Int, qty: Double) {
        if (index !in cart.indices) return
        if (qty <= 0) { cart.removeAt(index); return }
        val line = cart[index]
        // El peso de una etiqueta de báscula no se cambia a mano (con precio en la etiqueta, nunca).
        if (line.scale.isNotEmpty() && (line.packQty != 1.0 || !can(com.vitrinapos.data.Permission.CHANGE_PRICES))) {
            toast(if (line.scale.startsWith("peso:")) "El peso viene de la báscula. Para cambiarlo, quita la línea y vuelve a pesar."
                else "El peso viene de la etiqueta de la báscula. Para cambiarlo, quita la línea y escanea otra etiqueta.")
            return
        }
        if (line.serials.isNotEmpty()) {
            // Con IMEI: subir abre el selector; bajar quita los últimos IMEI elegidos.
            if (qty > line.qty) { unitPicker = line.productId; return }
            val keep = qty.toInt().coerceAtLeast(1)
            cart[index] = line.copy(qty = keep.toDouble(), serials = line.serials.take(keep))
            return
        }
        val limit = stockLimit(line.productId)
        val others = cart.filterIndexed { i, l -> i != index && l.productId == line.productId && line.productId != null }.sumOf { it.units }
        if (limit != null && others + qty * line.packQty > limit + 1e-9) {
            toastError(stockMessage(line.name, limit))
            val allowed = Math.floor((limit - others) / line.packQty + 1e-9).coerceAtLeast(0.0)
            if (allowed <= 0) cart.removeAt(index) else cart[index] = line.copy(qty = allowed)
            return
        }
        // Con ofertas, las sueltas se vuelven a repartir (al subir de 3 a 4 mentas entra "4 por 10").
        val p = line.productId?.let { id -> repo.products.value.firstOrNull { it.id == id } }
        if (p != null && splitsLoose(p) && line.isLoose(p)) { regroup(p, looseUnits(p) - line.units + qty * line.packQty); return }
        cart[index] = line.copy(qty = qty)
    }

    /** Hace falta el PIN de un administrador (hay usuarios y quien entró no es administrador). */
    val needsAdminAuth: Boolean get() {
        if (com.vitrinapos.data.Hr.loginUsers(repo.users.value).isEmpty()) return false
        return repo.currentUser.value?.role != com.vitrinapos.data.Roles.ADMIN
    }

    /** Quita una unidad del producto en el carrito (y la línea si llega a cero). */
    fun removeOne(productId: Long) {
        val i = cart.indexOfLast { it.productId == productId }
        if (i < 0) return
        val l = cart[i]
        if (l.scale.isNotEmpty()) { cart.removeAt(i); return }
        val p = repo.products.value.firstOrNull { it.id == productId }
        if (p != null && splitsLoose(p) && cart.any { it.isLoose(p) }) { regroup(p, (looseUnits(p) - 1).coerceAtLeast(0.0)); return }
        if (l.qty > 1) cart[i] = l.copy(qty = l.qty - 1, serials = l.serials.dropLast(1)) else cart.removeAt(i)
    }

    /**
     * Quita el producto de la línea del carrito (el zafacón rojo). Si el producto va con ofertas por cantidad,
     * se quitan todas sus unidades sueltas. Aparece "Deshacer" por si se tocó sin querer.
     */
    fun removeLine(index: Int) {
        val line = cart.getOrNull(index) ?: return
        val p = line.productId?.let { id -> repo.products.value.firstOrNull { it.id == id } }
        val gone = if (p != null && splitsLoose(p) && line.isLoose(p)) cart.filter { it.isLoose(p) } else listOf(line)
        val at = cart.indexOf(gone.first()).coerceAtLeast(0)
        cart.removeAll { l -> gone.any { it === l } }
        lastActivity = com.vitrinapos.data.Time.now()
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val name = line.name.substringBefore(" · ")
            val r = kotlinx.coroutines.withTimeoutOrNull(com.vitrinapos.ui.components.ToastKind.ACTION.ms) {
                snackbar.showSnackbar(com.vitrinapos.ui.components.ToastVisuals("Se quitó $name", com.vitrinapos.ui.components.ToastKind.ACTION, "Deshacer"))
            }
            if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) cart.addAll(at.coerceAtMost(cart.size), gone)
        }
    }

    fun clearCart() {
        cart.clear(); cartClient = null; cartDiscount = 0; cartQuoteId = null; cartPayMethod = null; cartPays.clear(); cartGiftPays.clear(); cartVoucher = null; cartPrepaid.clear(); cartWashId = null; cartWashPlan = null; cartInsurance = null; cartRx = null
        cartOrderId = null; cartEcfType = null; cartNote = ""; cartPriceAuth = ""; callNameTyped = null; cartEnvBack.clear()
        promoCart.clear()
        cartWholesale = false; cartWholesaleBy = ""; wholesaleClientSeen = null
    }

    // ---------- Venta al por mayor (85) ----------

    /** Toda la venta va por mayor: el cliente es "Cliente por mayor" o se tocó "Por mayor" en el carrito. */
    var cartWholesale by mutableStateOf(false)
    /** Quién dejó vender por mayor: [com.vitrinapos.data.Wholesale.BY_CLIENT], el encargado que puso su PIN o vacío (su permiso). */
    var cartWholesaleBy by mutableStateOf("")
    /** "Vender al por mayor": la ventana del PIN del encargado (quien vende no tiene el permiso). */
    var wholesaleAsk by mutableStateOf(false)
    /** El cliente que ya se vio en el carrito (para encender o apagar "Por mayor" solo al cambiar de cliente). */
    private var wholesaleClientSeen: Pair<Long?, Boolean>? = null

    fun wholesaleCfg(s: AppSettings = settingsNow) = com.vitrinapos.data.Wholesale.of(s)

    /** La venta al por mayor está encendida en Configuración (sin ella no sale nada de esto). */
    fun wholesaleOn(s: AppSettings = settingsNow): Boolean = s.wholesaleOn

    /** Pone o quita los precios por mayor del carrito (lo llama solo el carrito después de cada cambio; ver [keepWholesale]). */
    fun applyWholesale(s: AppSettings = settingsNow) {
        val c = wholesaleCfg(s)
        if (!c.on && cartWholesale) { cartWholesale = false; cartWholesaleBy = "" }
        // Apagada y sin nada por mayor en el carrito (lo de siempre): no se toca nada.
        if (!c.on && cart.none { it.wholesale > 0 }) return
        val now = cart.toList()
        val next = com.vitrinapos.data.Wholesale.reprice(now, repo.products.value.associateBy { it.id }, c, cartWholesale, s.currencySymbol)
        if (next === now) return
        if (next.size == now.size) next.forEachIndexed { i, l -> if (cart[i] != l) cart[i] = l }
        else { cart.clear(); cart.addAll(next) }
    }

    /** El botón "Por mayor" del carrito: lo apaga, o lo enciende con el permiso (sin él, pide el PIN de un encargado). */
    fun toggleWholesale() {
        if (cartWholesale) { cartWholesale = false; cartWholesaleBy = ""; applyWholesale(); return }
        if (!wholesaleOn()) return
        if (can(Permission.WHOLESALE)) { cartWholesale = true; cartWholesaleBy = ""; applyWholesale() } else wholesaleAsk = true
    }

    /** El encargado puso su PIN: toda la venta va por mayor. */
    fun wholesaleAuthorized(who: String) {
        wholesaleAsk = false
        cartWholesale = true; cartWholesaleBy = who.ifBlank { "Encargado" }
        applyWholesale()
    }

    /** Al cambiar de cliente: uno por mayor enciende "Por mayor" solo (no pide permiso: el dueño lo marcó); al quitarlo se apaga. */
    private fun followWholesaleClient(s: AppSettings) {
        val c = cartClient
        val key = c?.id to (c?.wholesale == 1L)
        if (key == wholesaleClientSeen) return
        wholesaleClientSeen = key
        if (s.wholesaleOn && c?.wholesale == 1L) { cartWholesale = true; cartWholesaleBy = com.vitrinapos.data.Wholesale.BY_CLIENT }
        else if (cartWholesaleBy == com.vitrinapos.data.Wholesale.BY_CLIENT) { cartWholesale = false; cartWholesaleBy = "" }
    }

    /** Corre mientras la app está abierta: cada cambio del carrito, del cliente o de la configuración pone los precios por mayor. */
    suspend fun keepWholesale() {
        kotlinx.coroutines.flow.combine(
            androidx.compose.runtime.snapshotFlow { Triple(cart.toList(), cartWholesale, cartClient?.id to cartClient?.wholesale) },
            repo.settings.map { com.vitrinapos.data.Wholesale.of(it) to it.currencySymbol }.distinctUntilChanged(),
        ) { a, _ -> a }.collect {
            val s = settingsNow
            followWholesaleClient(s)
            applyWholesale(s)
        }
    }

    // ---------- Ventas en espera ----------

    /** La hora para las ventas en espera (las pruebas la cambian para ver lo que lleva más de 30 minutos). */
    var clock: () -> Long = { com.vitrinapos.data.Time.now() }

    /**
     * Ventas en espera de este equipo (no se sincronizan ni apartan mercancía). Se guardan en la base local al momento,
     * así siguen ahí si se cierra la app o se va la luz. Son del equipo: cambiar de usuario no las borra.
     */
    val heldSales = mutableStateListOf<com.vitrinapos.data.HeldSale>().apply {
        addAll(com.vitrinapos.data.HeldSales.decode(runCatching { repo.metaGet(com.vitrinapos.data.HeldSales.KEY) }.getOrNull()))
    }

    /** "Poner en espera" abierta (con el botón o F8). */
    var holdAsk by mutableStateOf(false)

    /** Se retomó una venta con precios que cambiaron: la ventana para dejar el nuevo o volver al de antes. */
    var heldResume by mutableStateOf<HeldResume?>(null)

    data class HeldResume(val sale: com.vitrinapos.data.HeldSale, val changes: List<com.vitrinapos.data.HeldPriceChange>, val missing: List<String>)

    private fun saveHeld() {
        runCatching { repo.metaPut(com.vitrinapos.data.HeldSales.KEY, com.vitrinapos.data.HeldSales.encode(heldSales.toList())) }
    }

    /** Pone el carrito en espera con [name] (vacío = "Venta N") y lo deja listo para el siguiente cliente. */
    fun holdCart(name: String = ""): com.vitrinapos.data.HeldSale? {
        if (cart.isEmpty()) return null
        val byId = repo.products.value.associateBy { it.id }
        val who = repo.currentUser.value
        val sale = com.vitrinapos.data.HeldSale(
            id = java.util.UUID.randomUUID().toString(),
            name = name.replace('\n', ' ').trim().take(40).ifBlank { com.vitrinapos.data.HeldSales.nextName(heldSales) },
            heldAt = clock(), userId = who?.id, userName = who?.name.orEmpty(),
            lines = cart.map { com.vitrinapos.data.HeldSales.lineOf(it, it.productId?.let(byId::get)) },
            clientId = cartClient?.id, clientName = cartClient?.name.orEmpty(), discount = cartDiscount, quoteId = cartQuoteId,
            orderId = cartOrderId, ecfType = cartEcfType, note = cartNote,
            callName = callNameTyped?.takeIf { it.first == cartClient?.id }?.second, priceAuth = cartPriceAuth,
            payMethod = cartPayMethod, pays = cartPays.toList(), washId = cartWashId, washPlan = cartWashPlan, insurance = cartInsurance, rx = cartRx,
            wholesale = cartWholesale, wholesaleBy = cartWholesaleBy,
        )
        heldSales.add(sale)
        saveHeld()
        clearCart()
        return sale
    }

    /** "+ Nueva": la venta de ahora queda en espera (si tiene algo) y el carrito queda vacío. */
    fun newSale() { holdCart() }

    /**
     * Toca una venta en espera: pasa a ser la del carrito. La que estaba en el carrito (si tiene algo) queda en espera
     * como "Venta N". Los productos que ya no se venden se quitan; si un precio cambió, entra el nuevo y se pregunta.
     */
    fun resumeHeld(id: String) {
        val sale = heldSales.firstOrNull { it.id == id } ?: return
        if (cart.isNotEmpty()) holdCart()
        heldSales.removeAll { it.id == id }
        saveHeld()
        clearCart()
        val r = com.vitrinapos.data.HeldSales.resume(sale, repo.products.value)
        cart.addAll(r.lines)
        cartDiscount = sale.discount; cartQuoteId = sale.quoteId; cartOrderId = sale.orderId; cartEcfType = sale.ecfType; cartNote = sale.note
        cartPriceAuth = sale.priceAuth; cartPayMethod = sale.payMethod; cartPays.addAll(sale.pays)
        cartWashId = sale.washId; cartWashPlan = sale.washPlan; cartInsurance = sale.insurance; cartRx = sale.rx
        cartWholesale = sale.wholesale; cartWholesaleBy = sale.wholesaleBy
        sale.clientId?.let { cid ->
            val known = repo.clients.value.firstOrNull { it.id == cid }
            if (known != null) cartClient = known
            else scope.launch { runCatching { repo.clientById(cid) }.getOrNull()?.let { if (cart.isNotEmpty() && cartClient == null) cartClient = it } }
        }
        sale.callName?.let { callNameTyped = sale.clientId to it }
        if (r.changes.isNotEmpty()) heldResume = HeldResume(sale, r.changes, r.missing)
        else if (r.missing.isNotEmpty()) toastError(com.vitrinapos.data.HeldSales.missingText(r.missing))
    }

    /** "Dejar el precio de antes": las líneas que cambiaron vuelven al precio con que se pusieron en espera. */
    fun keepHeldPrices() {
        val r = heldResume ?: return
        heldResume = null
        if (!can(Permission.CHANGE_PRICES)) return
        r.changes.forEach { c -> cart.getOrNull(c.index)?.takeIf { it.productId == c.productId && it.price == c.new }?.let { cart[c.index] = it.copy(price = c.old) } }
    }

    /** "1 producto · RD$540.00" de una venta en espera (con su descuento). */
    fun heldTotal(sale: com.vitrinapos.data.HeldSale): Long = repo.totalsFor(sale.cart, sale.discount).total

    /** Borra una venta en espera (ya confirmado) y lo anota en la actividad. [why]: "Al cerrar la caja", por ejemplo. */
    fun deleteHeld(id: String, why: String = "") {
        val sale = heldSales.firstOrNull { it.id == id } ?: return
        heldSales.removeAll { it.id == id }
        saveHeld()
        logHeldDeleted(listOf(sale), why)
    }

    /** Borra todas las ventas en espera de este equipo (al cerrar la caja). */
    fun deleteAllHeld(why: String = "") {
        val gone = heldSales.toList()
        if (gone.isEmpty()) return
        heldSales.clear()
        saveHeld()
        logHeldDeleted(gone, why)
    }

    private fun logHeldDeleted(sales: List<com.vitrinapos.data.HeldSale>, why: String) {
        val sym = repo.settings.value.currencySymbol
        val texts = sales.map { s ->
            "Borró la venta en espera '${s.name}' (${com.vitrinapos.data.HeldSales.countText(s.count)}, ${com.vitrinapos.data.Money.format(heldTotal(s), sym)})"
        }
        scope.launch { texts.forEach { repo.logEvent(it, why) } }
    }

    // ---------- Vender y cobrar en caja ----------

    /** El pedido que se está cobrando (la venta queda a nombre de quien lo preparó). */
    var cartOrderId by mutableStateOf<Long?>(null)
    /** Comprobante con que abre el cobro (el que pidió el vendedor en el pedido). */
    var cartEcfType by mutableStateOf<Int?>(null)
    /** "Nota para caja" del pedido que se está armando. */
    var cartNote by mutableStateOf("")

    /** Lo que escribió el vendedor en "¿A nombre de quién?" y para qué cliente (si cambia el cliente, vuelve a su nombre). */
    private var callNameTyped by mutableStateOf<Pair<Long?, String>?>(null)

    /** "¿A nombre de quién?": el nombre para llamar al cliente en la caja y en la TV. Si no lo cambiaron, el del cliente. */
    val cartCallName: String
        get() = callNameTyped?.takeIf { it.first == cartClient?.id }?.second ?: com.vitrinapos.data.Orders.defaultCallName(cartClient?.name)

    fun setCartCallName(text: String) { callNameTyped = cartClient?.id to text.replace('\n', ' ').take(com.vitrinapos.data.Orders.CALL_NAME_MAX) }
    /** El administrador que autorizó con su PIN cambiar precios del pedido (regla "Con PIN"). */
    var cartPriceAuth by mutableStateOf("")

    /** Lo que hace este equipo con los pedidos (Configuración → Cobrar en caja). */
    fun orderStation(s: AppSettings = settingsNow): com.vitrinapos.data.OrderStation =
        com.vitrinapos.data.Orders.station(s, repo.deviceId, repo.localDeviceName, platform.isDesktop)

    /** Este equipo prepara pedidos para la caja (y quien entró tiene el permiso). */
    fun preparesOrders(s: AppSettings = settingsNow) = s.ordersOn && orderStation(s).sells && can(Permission.ORDER_PREPARE)
    /** Este equipo cobra los pedidos (menú "Pedidos en caja"; abajo, "En caja"). */
    fun chargesOrders(s: AppSettings = settingsNow) = s.ordersOn && orderStation(s).charges && can(Permission.ORDER_CHARGE)
    /** Despacho: este equipo entrega los pedidos pagados (menú "Por entregar"). */
    fun deliversOrders(s: AppSettings = settingsNow) = s.ordersOn && s.orderDispatch && orderStation(s).let { it.delivers || it.charges } && can(Permission.ORDER_DELIVER)
    /** Este equipo no cobra: en Vender, "Enviar a caja" va en lugar de "Cobrar". */
    fun onlySendsOrders(s: AppSettings = settingsNow) = preparesOrders(s) && !(orderStation(s).charges && can(Permission.SELL))

    /** Lo apartado en los pedidos por cobrar de esta sucursal (menos el pedido que se está cobrando). */
    // ---------- Áreas del negocio ----------

    /** Las áreas encendidas y con al menos un área activa. */
    fun areasOn(s: AppSettings = settingsNow): Boolean = s.areasOn && planHas(com.vitrinapos.data.PlanModules.AREAS) && repo.areas.value.any { it.active == 1L }

    /** Las áreas activas, en su orden. */
    fun activeAreas(): List<com.vitrinapos.db.Area> = repo.areas.value.filter { it.active == 1L }

    /** Las áreas que se ven en este equipo con el usuario de ahora (null = todas). */
    fun visibleAreas(s: AppSettings = settingsNow): List<Long>? = if (!areasOn(s)) null else repo.visibleAreas(s, repo.currentUser.value)

    /** Las áreas que se pueden elegir en Inicio, Reportes, Inventario… (las que ve este usuario en este equipo). */
    fun areaChoices(s: AppSettings = settingsNow): List<com.vitrinapos.db.Area> {
        if (!areasOn(s)) return emptyList()
        // En los reportes, el empleado ve sus áreas (el equipo no lo limita: es la caja la que vende solo la suya).
        val mine = if (s.areaUserOnly && repo.currentUser.value?.role != com.vitrinapos.data.Roles.ADMIN) com.vitrinapos.data.Areas.userAreas(repo.currentUser.value) else emptyList()
        return activeAreas().filter { mine.isEmpty() || it.id in mine }
    }

    /** "Todo el negocio" se puede elegir si el usuario ve todas las áreas. */
    fun seesAllAreas(s: AppSettings = settingsNow): Boolean = areaChoices(s).size == activeAreas().size

    /** El área elegida en Inicio, Reportes, Inventario, Gastos, Cierre de caja (null = todo el negocio). La comparten. */
    var areaFilter by mutableStateOf<Long?>(null)

    /** El área que se ve ahora: la elegida, o la del empleado si no puede ver todo el negocio. */
    fun reportArea(s: AppSettings = settingsNow): Long? {
        if (!areasOn(s)) return null
        val choices = areaChoices(s)
        val f = areaFilter
        return when {
            f != null && choices.any { it.id == f } -> f
            seesAllAreas(s) -> null
            else -> choices.firstOrNull()?.id
        }
    }

    /** El área de un producto (null con las áreas apagadas). */
    fun areaOf(p: Product?): com.vitrinapos.db.Area? = if (!areasOn()) null else repo.areaOf(p)?.let { id -> repo.areas.value.firstOrNull { it.id == id } }

    /**
     * "Cada caja vende solo su área": en este equipo no se agregan productos de otra área. Avisa ("Este producto es de
     * Ferretería: se cobra en la Caja 2") y devuelve true si no se puede.
     */
    fun areaBlocked(productId: Long?): Boolean {
        val s = settingsNow
        if (productId == null || !areasOn(s) || !s.areaDeviceOnly) return false
        val mine = com.vitrinapos.data.Areas.deviceAreas(s, repo.deviceId)
        if (mine.isEmpty()) return false
        val p = repo.products.value.firstOrNull { it.id == productId } ?: return false
        val a = repo.areaOf(p, s) ?: return false
        if (a in mine) return false
        platform.scanFeedback(false)
        toastError(com.vitrinapos.data.Areas.otherAreaText(s, repo.areas.value, a, repo.deviceId))
        return true
    }

    /** Lo apartado en pedidos por cobrar (producto → unidades). Lo que se cobra ahora (el pedido de este carrito) no cuenta. */
    fun reserved(orders: List<com.vitrinapos.db.SaleOrder> = repo.openOrders.value): Map<Long, Double> =
        repo.reservedMap(orders, repo.branchId, cartOrderId)

    /** Lleva el pedido al cobro: sus productos al carrito, su cliente y su comprobante. */
    fun chargeOrder(o: com.vitrinapos.db.SaleOrder) {
        if (o.status != com.vitrinapos.data.OrderStatus.OPEN && o.status != com.vitrinapos.data.OrderStatus.EXPIRED) { toast("El pedido ${o.number} ya está ${com.vitrinapos.data.Orders.lowerFirst(com.vitrinapos.data.OrderStatus.detail(o))}"); return }
        if (cartOrderId == o.id && cart.isNotEmpty()) { open(Screen.Checkout); return }
        if (cart.isNotEmpty()) { toast("Hay otra venta en el carrito: cóbrala primero o vacía el carrito"); return }
        clearCart()
        cart.addAll(com.vitrinapos.data.Orders.items(o))
        // Venta al por mayor: el pedido que se armó por mayor se cobra por mayor (así lo dejó quien lo preparó).
        if (com.vitrinapos.data.Wholesale.wholeSaleOf(cart, repo.products.value.associateBy { it.id }, wholesaleCfg())) { cartWholesale = true; cartWholesaleBy = "Pedido ${o.number}" }
        cartOrderId = o.id
        cartQuoteId = o.quoteId
        cartDiscount = o.discount
        cartEcfType = o.ecfType.toInt().takeIf { it > 0 }
        scope.launch {
            o.clientId?.let { repo.clientById(it) }?.let { cartClient = it }
            open(Screen.Checkout)
        }
    }

    /** Envía el carrito a la caja y abre "Enviado a caja". */
    suspend fun sendToCaja(ecfType: Int = 0): Boolean {
        val uid = java.util.UUID.randomUUID().toString()
        runCatching {
            repo.createOrder(uid, cart.toList(), cartClient, cartNote.trim(), ecfType, cartQuoteId, allowNoStock = canSellNoStock, discount = cartDiscount, callName = cartCallName)
        }.onFailure { toast(if (it.message == com.vitrinapos.data.Orders.CALL_NAME_MISSING) it.message!! else "No se pudo enviar: ${it.message}"); return false }
        clearCart()
        open(Screen.OrderSent(uid))
        return true
    }

    /** Lo escaneado o escrito en la caja: el QR del papelito (aunque no haya internet) o su número. Abre el pedido. */
    suspend fun openOrderByCode(text: String): com.vitrinapos.db.SaleOrder? {
        val q = com.vitrinapos.data.Orders.fromQr(text)
        val o = if (q != null) {
            runCatching { repo.orderFromQr(q) }.onFailure { toast(it.message ?: "No se pudo leer el papelito") }.getOrNull()?.let { repo.orderById(it) }
        } else repo.orderByCode(text)
        if (o == null && q == null) toast("No hay un pedido con el número ${text.trim()}")
        return o
    }

    // ---------- Lavadero ----------

    /** El turno del lavadero que se está cobrando (la venta queda unida a él). */
    var cartWashId by mutableStateOf<Long?>(null)
    /** La membresía o paquete de lavados que se vende (o renueva) con esta venta. */
    var cartWashPlan by mutableStateOf<com.vitrinapos.data.WashPlanSale?>(null)

    /** Vende (o renueva) un plan del lavadero: va al carrito con su cliente y abre el cobro. */
    fun sellWashPlan(plan: Product, client: Client, plates: List<String>, memberId: Long? = null) {
        if (cart.isNotEmpty() && (cartWashId != null || cartWashPlan != null)) { toast("Termina primero el cobro que está en el carrito"); return }
        cart.add(CartLine.of(plan).copy(trackStock = false, service = true))
        cartClient = client
        cartWashPlan = com.vitrinapos.data.WashPlanSale(plan.id, plates, memberId)
        open(Screen.Checkout)
    }

    /** Ventana "Escanear ticket" del lavadero (lector o cámara). */
    var washScanOpen by mutableStateOf(false)

    /** Lleva el turno a cobrar: sus servicios al carrito y su cliente, y abre el cobro. */
    fun chargeWash(t: com.vitrinapos.db.WashTicket) {
        if (t.saleId != null) { toast("Ese turno ya se cobró"); return }
        if (cart.isEmpty()) cartWashId = null
        if (cartWashId == t.id) { open(Screen.Checkout); return }
        if (cartWashId != null) { toast("Ya hay otro turno en el carrito: cóbralo primero o vacía el carrito"); return }
        cart.addAll(repo.washCartLines(t))
        cartWashId = t.id
        scope.launch {
            if (cartClient == null) t.clientId?.let { id -> repo.clientById(id) }?.let { cartClient = it }
            open(Screen.Checkout)
        }
    }

    // ---------- Reservas en línea ----------

    /** Reservas por atender (nuevas por internet o esperando confirmación): el número en "Reservas en línea" de cada módulo. */
    var bookingsNewWash by mutableStateOf(0)
    var bookingsNewSpa by mutableStateOf(0)
    fun bookingsNew(kind: String) = if (kind == com.vitrinapos.data.BookingKind.WASH) bookingsNewWash else bookingsNewSpa
    /** El módulo de una pantalla de reservas: el que dice, o el que tiene el negocio (lavadero primero). */
    fun bookingKindOf(kind: String): String = kind.takeIf { it in com.vitrinapos.data.BookingKind.all }
        ?: if (settingsNow.modCarwash || !settingsNow.modSpa) com.vitrinapos.data.BookingKind.WASH else com.vitrinapos.data.BookingKind.SPA
    /** Dirección pública de las reservas (https://reservas.… o https://api…/reservas); vacía sin nube. */
    /** Pantalla para clientes: la compra en vivo y el turno que se mandan a la TV. */
    val tvLive by lazy { TvLive(this) }
    /**
     * Promociones en el carrito (74): las aplica la caja sola; el cupón que dijo el cliente. Se crea con la app (no al primer
     * uso): su estado nacido dentro de un dibujo a medias no le avisaba a la pantalla cuando llegaban las promociones.
     */
    val promoCart = PromoCart(this)

    var bookingBaseUrl by mutableStateOf("")
    /** Ya se pidió a la nube la llave de los enlaces del taller en esta apertura (ver ensureRepairKey). */
    var repairKeyAsked = false
    suspend fun loadBookingBase() { graph.cloud?.let { c -> runCatching { c.bookingBase() }.getOrNull()?.let { bookingBaseUrl = it } } }

    /** Enlace del seguimiento en vivo de un ticket del lavadero (para el QR del ticket y el aviso por WhatsApp), con el de la página del lavadero. */
    fun washLiveLink(code: String): String? {
        val slug = com.vitrinapos.data.Bookings.washSlug(settingsNow)
        return if (bookingBaseUrl.isBlank() || slug.isBlank()) null else "$bookingBaseUrl/$slug/t/$code"
    }

    /** Enlace de la pantalla de turnos para la TV (con su clave y el enlace de la página del lavadero). */
    fun washScreenLink(): String? {
        val s = settingsNow
        val slug = com.vitrinapos.data.Bookings.washSlug(s)
        return if (bookingBaseUrl.isBlank() || slug.isBlank() || s.washScreenKey.isBlank()) null else "$bookingBaseUrl/$slug/pantalla?k=${s.washScreenKey}"
    }

    /** Reserva abierta en la ventana de la reserva (al escanear su código o tocarla en la lista). */
    var bookingShown by mutableStateOf<Long?>(null)

    /** La última reserva vista en la lista de cada módulo (la de antes de separar sirve para los dos). */
    fun bookingSeen(kind: String): Long = repo.metaGet("booking.seen.$kind")?.toLongOrNull() ?: repo.metaGet("booking.seen")?.toLongOrNull() ?: 0L
    /** Se vio la lista de un módulo: lo que llegó por internet deja de contar como nuevo (lo que espera confirmación sigue). */
    fun markBookingsSeen(kind: String, maxId: Long) { if (maxId > bookingSeen(kind)) runCatching { repo.metaPut("booking.seen.$kind", maxId.toString()) } }

    /** Mantiene al día el número de "Reservas" y avisa (con sonido) cuando llega una nueva por internet. */
    suspend fun watchBookings() {
        var known: Set<Long>? = null
        repo.bookings().collect { list ->
            fun pending(kind: String): Int {
                val seen = bookingSeen(kind)
                return list.count { it.kind == kind && (it.status == com.vitrinapos.data.BookingStatus.NEW ||
                    (it.source == com.vitrinapos.data.BookingSource.WEB && it.id > seen && it.status in com.vitrinapos.data.BookingStatus.live)) }
            }
            bookingsNewWash = pending(com.vitrinapos.data.BookingKind.WASH)
            bookingsNewSpa = pending(com.vitrinapos.data.BookingKind.SPA)
            val before = known
            known = list.map { it.id }.toSet()
            if (before != null) list.filter { it.id !in before && it.source == com.vitrinapos.data.BookingSource.WEB }.lastOrNull()?.let { b ->
                platform.scanFeedback(true)
                toast("Nueva reserva de ${if (b.kind == com.vitrinapos.data.BookingKind.WASH) "lavado" else "masaje"} por internet: ${b.clientName.substringBefore(' ')} · ${com.vitrinapos.data.Time.dayName(b.startAt)} ${com.vitrinapos.data.Time.time(b.startAt)}")
            }
        }
    }

    /** Abre el turno de un ticket escaneado (o escrito), o la reserva de un código "R-…". false si no es de ninguno. */
    suspend fun openWashByCode(code: String): Boolean {
        val c = code.trim().uppercase()
        if (com.vitrinapos.data.Bookings.looksLikeCode(c)) {
            val b = repo.bookingByCode(c) ?: run { toast("No se encontró esa reserva"); return false }
            platform.scanFeedback(true)
            bookingShown = b.id
            return true
        }
        com.vitrinapos.data.WashMembers.codeIn(c)?.let { card ->
            val m = repo.washMemberByCode(card) ?: run { toast("No se encontró ese carnet"); return false }
            val plate = com.vitrinapos.data.WashMembers.platesOf(m).firstOrNull() ?: run { toast("El carnet de ${m.clientName} no tiene placa"); return false }
            platform.scanFeedback(true)
            toast("Carnet de ${m.clientName} · ${m.planName}")
            open(Screen.WashTicketForm(plate = plate))
            return true
        }
        val t = repo.washByCode(c) ?: run {
            // También sirve la placa de un vehículo que está hoy en el lavadero.
            val plate = com.vitrinapos.data.Washes.plate(c)
            if (plate.length < 3) null
            else repo.washBoard().first().lastOrNull { it.plate == plate && it.status in com.vitrinapos.data.WashStatus.open }
        }
        if (t == null) { if (com.vitrinapos.data.Washes.looksLikeCode(c)) toast("Ese ticket no es de esta sucursal o no existe"); return false }
        platform.scanFeedback(true)
        val screen = Screen.WashTicketDetail(t.id)
        if (current != screen) open(screen)
        return true
    }

    // ---------- Etiquetas ----------

    /** Productos y copias a imprimir en el diseñador de etiquetas. */
    data class LabelItem(val productId: Long, val copies: Int)
    val labelJob = mutableStateListOf<LabelItem>()

    /** Producto recién creado: se pregunta si imprimir sus etiquetas. */
    var labelPrompt by mutableStateOf<Long?>(null)

    /**
     * Producto por peso recién guardado (nuevo o con otro nombre, precio, días o número) y la báscula tiene IP: se pregunta
     * "¿Enviarlo a la báscula ahora?". [thenLabels]: después se pregunta lo de las etiquetas (producto nuevo).
     */
    data class ScaleAsk(val productId: Long, val thenLabels: Boolean = false)
    var scaleAsk by mutableStateOf<ScaleAsk?>(null)

    fun openLabelsFor(items: List<LabelItem>) {
        labelJob.clear()
        labelJob.addAll(items.filter { it.copies > 0 })
        open(Screen.LabelDesigner)
    }

    // ---------- Mensajes ----------

    val snackbar = SnackbarHostState()

    /**
     * Un mensaje con un botón ("Se quitó «Arroz» · Deshacer") que se ve [ms] milisegundos. Si tocan el botón, [onAction]
     * corre aquí (aunque ya se haya salido de la pantalla).
     */
    fun toastAction(msg: String, action: String, ms: Long = com.vitrinapos.ui.components.ToastKind.ACTION.ms, onAction: suspend () -> Unit) {
        show(com.vitrinapos.ui.components.ToastVisuals(msg, com.vitrinapos.ui.components.ToastKind.ACTION, action), ms) { onAction() }
    }

    /**
     * Un aviso: la pastilla de arriba (ver [com.vitrinapos.ui.components.ToastHost]). Verde y 2 segundos si salió bien;
     * rojo y 4 si es un problema ("No se pudo…", "No hay…": se reconoce por lo que dice, o usar [toastError]).
     */
    /** Aviso de "copiado": no sale si el teléfono ya lo avisa (si no, se veían dos avisos a la vez). */
    fun toastCopied(msg: String) { if (!platform.systemConfirmsCopy) toast(msg) }

    fun toast(msg: String) {
        // Un toque repetido se detiene sin mensaje (queda vacío o solo con el comienzo "No se pudo…:").
        if (msg.isBlank() || msg.trimEnd().endsWith(":")) return
        val kind = com.vitrinapos.ui.components.Toasts.kindOf(msg)
        show(com.vitrinapos.ui.components.ToastVisuals(msg, kind), kind.ms)
    }

    /** Un aviso sencillo (pastilla oscura, sin botón) que se ve [ms] milisegundos: "Pulsa atrás otra vez para salir". */
    fun info(msg: String, ms: Long = com.vitrinapos.ui.components.ToastKind.SUCCESS.ms) {
        show(com.vitrinapos.ui.components.ToastVisuals(msg, com.vitrinapos.ui.components.ToastKind.ACTION), ms)
    }

    /** Un aviso de problema (rojo, 4 segundos), aunque no empiece con "No…". */
    fun toastError(msg: String) {
        if (msg.isBlank()) return
        show(com.vitrinapos.ui.components.ToastVisuals(msg, com.vitrinapos.ui.components.ToastKind.ERROR), com.vitrinapos.ui.components.ToastKind.ERROR.ms)
    }

    /** Un aviso con un botón ("Abrir"); [onAction] corre si se toca. */
    fun toast(msg: String, action: String, onAction: () -> Unit) {
        show(com.vitrinapos.ui.components.ToastVisuals(msg, com.vitrinapos.ui.components.ToastKind.ACTION, action), com.vitrinapos.ui.components.ToastKind.ACTION.ms) { onAction() }
    }

    /** El último aviso (para las pruebas). */
    var lastToast: String? = null
        private set

    private fun show(v: com.vitrinapos.ui.components.ToastVisuals, ms: Long, onAction: (suspend () -> Unit)? = null) {
        lastToast = v.message
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = kotlinx.coroutines.withTimeoutOrNull(ms) { snackbar.showSnackbar(v) }
            if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) onAction?.invoke()
        }
    }

    /** Cuántos artículos vio por última vez la barra del carrito (para que brille solo cuando suben). */
    internal var cartSeenCount = 0.0

    /**
     * Algo entró al carrito. En Vender no sale aviso (lo dicen el número naranja del producto y la barra del carrito, que
     * brilla y hace vibrar suave el celular); desde otra pantalla sí sale [msg] arriba.
     */
    fun added(msg: String) {
        if (current != Screen.Pos) toast(msg)
    }

    // ---------- Impresión ----------

    /** Lo asigna la interfaz: en Android pide permiso de Bluetooth antes de imprimir. */
    var requestPrinterPermission: (onGranted: () -> Unit) -> Unit = { it() }

    /**
     * El permiso de Bluetooth solo hace falta para una impresora Bluetooth: con una de red (IP) o USB se imprime
     * directo, aunque la persona haya negado el Bluetooth.
     */
    fun withPrinterPermission(printerId: String, onGranted: () -> Unit) {
        if (com.vitrinapos.data.PrinterLink.needsBluetooth(printerId, platform.isDesktop)) requestPrinterPermission(onGranted) else onGranted()
    }

    fun print(ticket: Ticket, settings: AppSettings = settingsNow, onNoPrinter: (() -> Unit)? = null) {
        val s = settings
        if (s.printerId.isBlank()) {
            toast("Elige una impresora en Configuración")
            onNoPrinter?.invoke()
            return
        }
        withPrinterPermission(s.printerId) {
            scope.launch {
                val result = runCatching {
                    val logo = withContext(platform.io) { ticketLogo(s) }
                    sendToPrinter(PrinterDevice(s.printerId, s.printerName), ticket.escPos(s.ticketAscii, s.openDrawer, logo = logo))
                }
                result.fold({ toast("Ticket enviado a ${s.printerName.ifBlank { "la impresora" }}" + lastPrintRoute.takeIf { it.isNotBlank() }?.let { " · por $it" }.orEmpty()) }, { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    // Apagada o sin cable: se dice así y se reintenta desde el aviso (la impresora guardada no se toca).
                    val msg = if (e is com.vitrinapos.print.PrinterOffException) e.message.orEmpty() else "No se pudo imprimir: ${e.message ?: "revisa la impresora"}"
                    toastAction(msg, "Reintentar", ms = 10_000) { print(ticket, settings, onNoPrinter) }
                })
            }
        }
    }

    private var logoCache: Pair<String, com.vitrinapos.print.MonoBitmap?>? = null

    /**
     * Logo del negocio listo para la impresora térmica (2.6): en puntos negros, tramado y del ancho del papel.
     * Null si no hay logo o si está apagado en Configuración. Se guarda para no volver a prepararlo en cada ticket.
     */
    fun ticketLogo(s: AppSettings = settingsNow): com.vitrinapos.print.MonoBitmap? {
        if (!s.ticketLogo) return null
        val file = repo.imageFile(s.logoPath) ?: return null
        val key = "${file.path}:${file.lastModified()}:${s.paperWidthMm}"
        logoCache?.takeIf { it.first == key }?.let { return it.second }
        val logo = runCatching {
            val img = platform.decodeImage(file, 1024) ?: return@runCatching null
            val px = IntArray(img.width * img.height)
            img.readPixels(px, 0, 0, img.width, img.height)
            val dots = com.vitrinapos.print.LogoRaster.logoDots(s.paperWidthMm)
            com.vitrinapos.print.LogoRaster.fromArgb(px, img.width, img.height, dots, dots * 2 / 3)
        }.getOrNull()
        logoCache = key to logo
        return logo
    }

    /**
     * Envía bytes a una impresora: de red (IP), USB directa, Bluetooth o instalada en la computadora.
     *
     * En la computadora, si la guardada no responde por donde se guardó, se busca sola (sin tocar la configuración):
     * - "USB directo" que la Mac tomó al encenderse (la agregó en Ajustes del Sistema): se imprime por la impresora del
     *   sistema que es esa misma ([com.vitrinapos.data.PrinterQueues.queueForUsb]);
     * - una impresora de la computadora que el sistema volvió a agregar con otro nombre (POS_80 → POS_80_2): la de la misma
     *   dirección ([com.vitrinapos.data.PrinterQueues.queueFor]).
     * La que sirvió queda anotada en este equipo ("printer.queue.<id>") para probarla primero la próxima vez.
     */
    suspend fun sendToPrinter(device: PrinterDevice, bytes: ByteArray) = printLock.withLock { sendToPrinterNow(device, bytes) }

    /** Por dónde salió el último ticket ("USB directo", "la cola de la computadora POS_80", "la red"…), para el aviso. */
    @Volatile var lastPrintRoute: String = ""
        private set

    /** Un ticket a la vez: dos impresiones seguidas (venta y copia) no se mezclan en la impresora. */
    private val printLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun sendToPrinterNow(device: PrinterDevice, bytes: ByteArray) = withContext(platform.io) {
        val net = com.vitrinapos.print.NetworkPrinter.parse(device.id)
        if (net != null) { lastPrintRoute = "la red"; return@withContext com.vitrinapos.print.NetworkPrinter.send(net.first, net.second, bytes) }
        if (!platform.isDesktop) { lastPrintRoute = ""; return@withContext platform.printRaw(device, bytes) }
        val usb = device.id.startsWith(com.vitrinapos.data.PrinterLink.USB_PREFIX)
        val queueKey = "printer.queue.${device.id}"
        val uriKey = "printer.uri.${device.id}"
        suspend fun viaSystem(e: com.vitrinapos.print.PrinterException, find: (Map<String, String>) -> String?) {
            val q = find(platform.systemPrinterUris())?.takeIf { it != device.id } ?: throw e
            platform.printRaw(PrinterDevice(q, q), bytes)
            lastPrintRoute = "la cola de la computadora \"$q\""
            if (repo.metaGet(queueKey) != q) repo.metaPut(queueKey, q)
        }
        try {
            platform.printRaw(device, bytes)
            lastPrintRoute = if (usb) "USB directo" else "la cola de la computadora \"${device.id}\""
            // La dirección de la impresora de la computadora (usb://…), para encontrarla si el sistema le cambia el nombre.
            if (!usb && repo.metaGet(uriKey) == null) platform.systemPrinterUris()[device.id]?.takeIf { it.isNotBlank() }?.let { repo.metaPut(uriKey, it) }
        } catch (e: com.vitrinapos.print.PrinterBusyException) {
            viaSystem(e) { com.vitrinapos.data.PrinterQueues.queueForUsb(device.name, it, repo.metaGet(queueKey)) }
        } catch (e: com.vitrinapos.print.PrinterOffException) {
            if (usb) throw e
            viaSystem(e) { com.vitrinapos.data.PrinterQueues.queueFor(device.id, it, repo.metaGet(uriKey)) ?: repo.metaGet(queueKey)?.takeIf { q -> q in it } }
        }
    }

    /**
     * "Imprimir prueba" de Configuración: un ticket corto con el nombre del negocio, por dónde está conectada y
     * "Si lees esto, la impresora quedó lista". Devuelve el motivo si no se pudo (null si salió).
     */
    suspend fun printTest(s: AppSettings): String? {
        if (s.printerId.isBlank()) return "Primero elige la impresora."
        return runCatching {
            sendToPrinter(PrinterDevice(s.printerId, s.printerName), Ticket.connectionTest(s, printerWhere(s.printerId, s.printerName)).escPos(s.ticketAscii, s.openDrawer))
        }.fold({ null }, {
            if (it is kotlinx.coroutines.CancellationException) throw it
            it.message ?: "No se pudo imprimir. Revisa la impresora."
        })
    }

    /** Por dónde está conectada la impresora, como sale en la prueba: "Red · 192.168.1.50:9100", "USB directo"… */
    fun printerWhere(id: String, name: String): String {
        com.vitrinapos.print.NetworkPrinter.parse(id)?.let { (h, p) -> return "Red · $h:$p" }
        return when (com.vitrinapos.data.PrinterLink.of(id, platform.isDesktop)) {
            com.vitrinapos.data.PrinterLink.USB -> if (id.startsWith(com.vitrinapos.data.PrinterLink.USB_PREFIX)) "USB directo · $name" else "Impresora de la computadora · $name"
            else -> "Bluetooth · $name"
        }
    }

    /**
     * Imprime etiquetas en la etiquetadora de este equipo. Cada producto se dibuja una vez
     * y la impresora repite las copias. [onProgress] recibe (hechas, total).
     */
    suspend fun printLabels(
        options: com.vitrinapos.labels.LabelOptions,
        labels: List<Pair<com.vitrinapos.labels.LabelContent, Int>>,
        measurer: androidx.compose.ui.text.TextMeasurer,
        settings: AppSettings = settingsNow,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ) {
        require(settings.labelPrinterId.isNotBlank()) { "Elige la etiquetadora en Configuración → Etiquetadora" }
        val cfg = settings.labelPrinter
        val device = PrinterDevice(settings.labelPrinterId, settings.labelPrinterName)
        // De a pocas etiquetas por envío para que la impresora no se quede sin memoria.
        labels.chunked(6).forEachIndexed { i, chunk ->
            val maps = chunk.map { (c, n) -> com.vitrinapos.labels.LabelRaster.render(options, c, cfg, measurer) to n }
            sendToPrinter(device, com.vitrinapos.labels.LabelEncoder.encode(cfg, options, maps))
            onProgress(minOf((i + 1) * 6, labels.size), labels.size)
        }
    }
}

/** Permisos que abren cada pantalla (basta con uno). Vacío = cualquiera puede entrar. */
fun requiredPermission(screen: Screen): List<com.vitrinapos.data.Permission> {
    return when (screen) {
        Screen.Pos, is Screen.Scanner -> listOf(Permission.SELL, Permission.ORDER_PREPARE)
        Screen.Checkout -> listOf(Permission.SELL, Permission.ORDER_CHARGE)
        Screen.OrderNew, is Screen.OrderSent -> listOf(Permission.ORDER_PREPARE)
        Screen.OrdersToCharge, is Screen.OrderDetail -> listOf(Permission.ORDER_CHARGE)
        Screen.OrdersToDeliver -> listOf(Permission.ORDER_DELIVER, Permission.ORDER_CHARGE)
        Screen.OrderSettings, Screen.AreaSettings, Screen.LoyaltySettings, Screen.WholesaleSettings, Screen.StaffCardSettings -> listOf(Permission.SETTINGS)
        Screen.Authorizations -> listOf(Permission.REPORTS, Permission.AUDIT, Permission.SETTINGS)
        is Screen.ProductForm, Screen.Categories -> listOf(Permission.CATALOG_EDIT)
        Screen.StockMoves, Screen.StockCount, is Screen.StockCountDetail, is Screen.Kardex, is Screen.ProductUnits -> listOf(Permission.ADJUST_STOCK)
        is Screen.StockEntry, Screen.Purchases, is Screen.PurchaseDetail, Screen.MeatIntake, is Screen.ReceiveGoods -> listOf(Permission.PURCHASES)
        Screen.MeatPieces, is Screen.MeatBreakdown -> listOf(Permission.ADJUST_STOCK, Permission.PURCHASES)
        Screen.Inventory -> listOf(Permission.ADJUST_STOCK, Permission.PURCHASES)
        Screen.ProductSheet -> listOf(Permission.CATALOG_EDIT, Permission.ADJUST_STOCK)
        Screen.Activity -> listOf(Permission.AUDIT)
        is Screen.MergeProducts, Screen.ImportProducts, Screen.ExportProducts, Screen.ScanCreate, is Screen.LoadTemplate, Screen.SetPrices -> listOf(Permission.CATALOG_EDIT)
        Screen.ImeiSearch -> listOf(Permission.ADJUST_STOCK, Permission.SALES_HISTORY)
        is Screen.SaleReturn -> listOf(Permission.RETURNS)
        Screen.ChangeVouchers, is Screen.ChangeVoucherDetail -> listOf(Permission.SELL, Permission.RETURNS, Permission.SALES_HISTORY)
        Screen.Clients, is Screen.ClientForm, is Screen.ClientDetail -> listOf(Permission.CLIENTS)
        Screen.Suppliers, is Screen.SupplierForm -> listOf(Permission.SUPPLIERS)
        Screen.Envases -> listOf(Permission.SUPPLIERS, Permission.PURCHASES, Permission.ADJUST_STOCK, Permission.CATALOG_EDIT)
        // Pedidos a domicilio (77): quien vende (o prepara pedidos) y quien recibe el efectivo del mensajero en la caja.
        Screen.Deliveries, is Screen.DeliveryDetail -> listOf(Permission.SELL, Permission.ORDER_PREPARE, Permission.CASH)
        is Screen.DeliveryForm -> listOf(Permission.SELL, Permission.ORDER_PREPARE)
        // Vitrina Pedidos (81): la configuración de la página de pedidos (la ve quien tiene Configuración).
        Screen.ShopSettings -> listOf(Permission.SETTINGS)
        Screen.CatalogSettings -> listOf(Permission.SETTINGS)
        Screen.Quotes, is Screen.QuoteEditor -> listOf(Permission.QUOTES)
        Screen.SalesHistory -> listOf(Permission.SALES_HISTORY)
        Screen.Receivables -> listOf(Permission.COLLECT, Permission.SALES_HISTORY, Permission.PERSONAL_DEBTS)
        // Deudas sin venta: la personal, solo con su permiso; la del negocio, quien vende a crédito (anotarla) o cobra (verla).
        is Screen.DebtForm -> if (screen.kind == com.vitrinapos.data.Debts.PERSONAL) listOf(Permission.PERSONAL_DEBTS) else listOf(Permission.SELL_CREDIT)
        is Screen.DebtDetail -> listOf(Permission.COLLECT, Permission.SALES_HISTORY, Permission.PERSONAL_DEBTS)
        // Fiados de equipos (88): verlos y cobrar, quien cobra abonos o los maneja; hacer uno, quien los maneja.
        Screen.Fiados, is Screen.FiadoDetail, Screen.FiadoRoute -> listOf(Permission.FIADOS, Permission.COLLECT)
        is Screen.FiadoNew -> listOf(Permission.FIADOS)
        Screen.FiadoReports -> listOf(Permission.FIADOS, Permission.REPORTS)
        Screen.FiadoSettings -> listOf(Permission.SETTINGS)
        Screen.WhatsAppSettings -> listOf(Permission.SETTINGS)
        Screen.PayPlan, Screen.SpaSetup, Screen.MyPlan, Screen.ChangePlan -> listOf(Permission.SETTINGS)
        Screen.Insurance, is Screen.InsurerClaims, is Screen.InsuranceClaimDetail -> listOf(Permission.REPORTS)
        Screen.Expiry -> listOf(Permission.ADJUST_STOCK, Permission.PURCHASES)
        Screen.ControlledBook -> listOf(Permission.REPORTS, Permission.ADJUST_STOCK)
        Screen.Reorder -> listOf(Permission.PURCHASES)
        is Screen.Production -> listOf(Permission.ADJUST_STOCK)
        Screen.PharmaTv -> listOf(Permission.SETTINGS)
        Screen.GiftCards, is Screen.GiftBatchDetail, is Screen.GiftRedeem -> listOf(Permission.SELL)
        Screen.Payables, is Screen.PayableDetail, is Screen.PayableForm, Screen.PurchaseEcf -> listOf(Permission.PURCHASES)
        Screen.Memberships -> listOf(Permission.SELL, Permission.CLIENTS)
        Screen.WashHome, Screen.WashBoard, is Screen.WashTicketForm, is Screen.WashTicketDetail, Screen.SpaHome, is Screen.Bookings, is Screen.BookingForm, Screen.WashTv -> listOf(Permission.SELL)
        Screen.WashServices -> listOf(Permission.CATALOG_EDIT)
        Screen.WashWashers, Screen.WashReports, Screen.WashMembersReport -> listOf(Permission.REPORTS)
        Screen.WashVehicles, is Screen.WashVehicle, Screen.WashMembers -> listOf(Permission.SELL)
        Screen.WashPlans -> listOf(Permission.CATALOG_EDIT)
        Screen.WashSetup -> listOf(Permission.SETTINGS)
        is Screen.Warehouses, is Screen.MoveStock -> listOf(Permission.ADJUST_STOCK, Permission.PURCHASES)
        is Screen.GiftBatchForm -> listOf(Permission.CATALOG_EDIT, Permission.SETTINGS)
        Screen.Spa, is Screen.SessionTicket, Screen.Agenda, is Screen.AppointmentForm, is Screen.AppointmentDetail, Screen.AgendaReminders, is Screen.GiftCard -> listOf(Permission.SELL, Permission.CLIENTS)
        is Screen.CreditReceipt -> listOf(Permission.COLLECT, Permission.SALES_HISTORY)
        is Screen.SaleDetail -> listOf(Permission.SALES_HISTORY, Permission.SELL)
        Screen.Reports, Screen.DgiiReports, is Screen.Dgii606, Screen.PromoReport -> listOf(Permission.REPORTS)
        Screen.PayOnline -> listOf(Permission.SETTINGS)
        Screen.ScaleLabels -> listOf(Permission.SETTINGS, Permission.CATALOG_EDIT)
        // Enviar a la báscula de etiquetas: quien imprime etiquetas o edita productos (traer de la báscula pide editar productos).
        Screen.ScaleSend -> listOf(Permission.LABELS, Permission.CATALOG_EDIT)
        // La báscula es de cada equipo (como la impresora): la puede conectar quien vende.
        Screen.ScaleDevice -> listOf(Permission.SETTINGS, Permission.SELL)
        // Recursos Humanos: cada parte con su permiso; "Usuarios y permisos" sigue viéndolo todo.
        Screen.Employees, is Screen.EmployeeFile -> listOf(Permission.HR_STAFF, Permission.HR_LEAVE, Permission.HR_PAY, Permission.USERS)
        is Screen.EmployeeForm, is Screen.EmployeeAttendance -> listOf(Permission.HR_STAFF, Permission.USERS)
        // Modo ponchador: las fotos de las marcas solo las ve Recursos Humanos; encenderlo lo pide también con su PIN.
        Screen.PunchPhotos -> listOf(Permission.HR_STAFF, Permission.USERS)
        Screen.PonchadorSettings -> listOf(Permission.SETTINGS, Permission.HR_STAFF, Permission.USERS)
        is Screen.Severance -> listOf(Permission.HR_PAY, Permission.USERS)
        Screen.Accounting, is Screen.YearClose -> listOf(Permission.REPORTS)
        Screen.EmployeeAdvances -> listOf(Permission.HR_PAY, Permission.USERS)
        Screen.EmployeeVacations -> listOf(Permission.HR_LEAVE, Permission.USERS)
        Screen.PaymentsReceived -> listOf(Permission.SALES_HISTORY, Permission.SETTINGS)
        Screen.Cash -> listOf(Permission.CASH)
        // Caja y bancos: quien maneja la caja la ve (sin los saldos de los bancos); los bancos, con su permiso.
        Screen.Banks -> listOf(Permission.CASH, Permission.BANKS)
        is Screen.BankAccount, is Screen.CardDeposit, is Screen.BankRecon, Screen.MoneyFlow -> listOf(Permission.BANKS)
        Screen.Taller, is Screen.RepairReceive, is Screen.RepairDetail -> listOf(Permission.WORKSHOP, Permission.WORKSHOP_DELIVER)
        is Screen.RepairDeliver, is Screen.RepairDeliverMany -> listOf(Permission.WORKSHOP_DELIVER)
        // Piezas usadas: quien trabaja en el taller; la ganancia, solo quien ve los costos.
        Screen.WorkshopReport -> listOf(Permission.WORKSHOP, Permission.REPORTS)
        Screen.RepairStatuses -> listOf(Permission.SETTINGS)
        Screen.Labels, Screen.LabelDesigner, Screen.LabelPrinter -> listOf(Permission.LABELS)
        Screen.Network -> listOf(Permission.NETWORK)
        Screen.Branches, is Screen.BranchDetail -> listOf(Permission.SETTINGS, Permission.REPORTS)
        Screen.Transfers, Screen.NewTransfer -> listOf(Permission.ADJUST_STOCK)
        Screen.Users, is Screen.UserDetail -> listOf(Permission.USERS)
        Screen.Fiscal, Screen.FiscalEmitter, Screen.FiscalCert, Screen.FiscalDgii, is Screen.FiscalDgiiStep, Screen.FiscalSequences,
        Screen.FiscalServices -> listOf(Permission.FISCAL)
        // Facturas recibidas: quien maneja la facturación (aprobar o rechazar) y quien entra las compras (entrar la mercancía).
        Screen.FiscalReceived, is Screen.FiscalReceivedDetail -> listOf(Permission.FISCAL, Permission.PURCHASES)
        is Screen.EcfGoods -> listOf(Permission.PURCHASES)
        Screen.FiscalDocs -> listOf(Permission.FISCAL, Permission.SALES_HISTORY)
        else -> emptyList()
    }
}
