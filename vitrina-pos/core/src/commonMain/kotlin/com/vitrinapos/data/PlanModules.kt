package com.vitrinapos.data

/**
 * Módulos que se venden por plan: la clave (corta y estable, la guarda la base central) y su nombre en español.
 * Lo usan el servidor (reglas, panel, cobros) y la app (candados y "Disponible en el plan …").
 *
 * Sin cuenta en la nube no hay plan: en la app todo queda abierto (uso local).
 */
object PlanModules {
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
    const val SPA = "spa"
    const val CARWASH = "carwash"
    const val PHARMA = "farmacia"
    const val INSURANCE = "seguros"
    const val REORDER = "pedido"
    const val BOOKING = "reservas"
    const val MEMBERSHIPS = "membresias"
    const val TV = "pantalla"
    const val COMMISSIONS = "comisiones"

    /** Escanear y crear, catálogo Vitrina, "Catálogo listo para tu negocio" y "Poner precios". */
    const val SCAN = "escanear"
    /** Cuentas de banco, depósitos, transferencias por confirmar, pagar desde el banco, tarjetas, cuadre y flujo de dinero (la caja sigue en ventas). */
    const val BANKS = "bancos"
    /** Áreas del negocio (colmado y ferretería con un solo RNC). */
    const val AREAS = "areas"
    /** Vender y cobrar en caja: el vendedor arma el pedido y la caja lo cobra. */
    const val ORDERS = "cobrarcaja"
    /** Báscula conectada a la caja y enviar productos a la báscula de etiquetas (leer las etiquetas sigue en etiquetas). */
    const val SCALE = "bascula"
    /** Ponchador: tableta en la entrada para marcar con PIN o carnet. */
    const val PONCHADOR = "ponchador"
    /** Recursos Humanos y nómina: permisos y vacaciones, nómina, préstamos, volantes, horas extras, regalía, TSS/IR-3 y liquidación. */
    const val HR = "rrhh"
    /** Fiados de equipos (88): vender celulares en cuotas con contrato, recordatorios y la página del cliente. */
    const val FIADOS = "fiados"

    /** Todos los módulos con su nombre, en el orden en que se muestran. */
    val labels: Map<String, String> = linkedMapOf(
        SALES to "Ventas y caja",
        INVENTORY to "Inventario",
        QUOTES to "Cotizaciones",
        LABELS to "Etiquetas",
        SCAN to "Escanear y crear y plantillas de productos",
        BANKS to "Caja y bancos",
        AREAS to "Áreas del negocio",
        ORDERS to "Vender y cobrar en caja (pedidos)",
        SCALE to "Báscula conectada",
        PONCHADOR to "Ponchador (tableta en la entrada)",
        HR to "Recursos Humanos y nómina",
        VARIANTS to "Variantes",
        MULTI to "Varios equipos",
        FISCAL to "Facturación electrónica",
        AUDIT to "Actividad",
        WORKSHOP to "Taller",
        IMEI to "IMEI y serie",
        SPA to "Centro de masajes",
        CARWASH to "Lavadero",
        PHARMA to "Farmacia",
        INSURANCE to "Seguros (ARS)",
        REORDER to "Pedido sugerido",
        BOOKING to "Reservas en línea",
        MEMBERSHIPS to "Membresías",
        TV to "Pantalla en la TV",
        COMMISSIONS to "Comisiones",
        FIADOS to "Fiados de equipos",
    )

    /** Van en todos los planes (no se pueden quitar). */
    val always: Set<String> = setOf(SALES)

    /** Los módulos que separan los planes desde la 1.87 (antes los traían todos). */
    val NEW_187: List<String> = listOf(SCAN, BANKS, AREAS, ORDERS, SCALE, PONCHADOR, HR)

    fun label(key: String): String = labels[key] ?: key.replaceFirstChar { it.uppercase() }

    /** Lo que trae cada módulo nuevo, para el candado ("¿Qué incluye?"). */
    val includes: Map<String, List<String>> = mapOf(
        SCAN to listOf("Escanear y crear: pasar el lector y crear los productos", "Nombre, categoría y foto del catálogo Vitrina", "Catálogo listo para tu negocio", "Poner precios en lista"),
        BANKS to listOf("Cuentas de banco y sus saldos", "Depositar el efectivo de la caja", "Transferencias por confirmar", "Pagar desde el banco y depósitos de tarjetas", "Cuadrar con el estado de cuenta y flujo de dinero"),
        AREAS to listOf("Colmado y ferretería con un solo RNC", "Cada producto y cada caja con su área", "Ventas, cierre y ganancias por área"),
        ORDERS to listOf("El vendedor arma el pedido y lo envía a la caja", "El cajero lo busca o escanea y cobra", "Despacho y llamado en la TV"),
        SCALE to listOf("La báscula conectada a la caja", "El peso pasa solo al vender", "Tara, peso mínimo y pesables", "Enviar los precios a la báscula de etiquetas"),
        PONCHADOR to listOf("Una tableta en la entrada para marcar", "PIN de ponchar o carnet con QR", "Foto al marcar y \"Revisar fotos de hoy\""),
        HR to listOf("Permisos y vacaciones", "Nómina con TSS e ISR y volantes", "Préstamos, aumentos y horas extras", "Regalía y liquidación", "Pago de la TSS y el IR-3"),
        FIADOS to listOf("Fiar celulares en cuotas (semanal, quincenal o mensual)", "Contrato firmado en la pantalla, en PDF", "Recordatorios por WhatsApp y correo", "La página del cliente para ver y pagar sus cuotas", "Reportes de cartera y atrasos"),
    )
}
