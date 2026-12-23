package com.vitrinapos.data

/** Configuración del negocio. Se guarda como pares clave/valor en la tabla `setting`. */
data class AppSettings(
    val businessName: String = "Mi Tienda",
    val businessTagline: String = "",
    val address: String = "",
    val phone: String = "",
    val taxId: String = "",
    val logoPath: String? = null,
    val currencySymbol: String = "$",
    val taxName: String = "ITBIS",
    val taxRate: Double = 18.0,
    val pricesIncludeTax: Boolean = true,
    val paperWidthMm: Int = 80,
    val printerId: String = "",
    val printerName: String = "",
    /** Cómo se conecta la impresora de tickets ([PrinterLink]: usb, net o bt). Vacío: lo dice [printerId] (las de antes). */
    val printerLink: String = "",
    val ticketFooter: String = "¡Gracias por su compra!",
    val ticketAscii: Boolean = false,
    /**
     * Diseño del ticket (uno de [TICKET_DESIGNS]): CLASSIC = "Ordenado" (columnas), MODERN = "Moderno" (franjas) y los
     * demás de la galería. Es del negocio: todos los equipos imprimen igual.
     */
    val ticketDesign: String = "CLASSIC",
    /** Diseño "Con redes y QR": el enlace del QR al pie (WhatsApp, Instagram…). Vacío = sin QR. */
    val ticketQrLink: String = "",
    /** Imprimir el logo del negocio arriba del ticket. */
    val ticketLogo: Boolean = true,
    /** Código de barras de la venta al final del ticket (para buscarla rápido al devolver). */
    val ticketBarcode: Boolean = true,
    val autoPrint: Boolean = true,
    val openDrawer: Boolean = false,
    val quoteValidDays: Int = 15,
    val quoteTerms: String = "Precios sujetos a disponibilidad de inventario. Garantía de 30 días por defecto de fábrica.",
    val sellerName: String = "",
    val pin: String = "",
    val lastBackupAt: Long = 0,
    val onboarded: Boolean = false,
    // Taller
    val repairDiagnosisFee: Long = 30000,
    val repairWarrantyDays: Int = 30,
    val repairAbandonDays: Int = 90,
    val repairStatuses: String = "",
    // Reglas de venta
    val requireCash: Boolean = true,
    val maxDiscountPct: Int = 10,
    /** El administrador (o la tienda sin usuarios) puede vender sin existencias. Apagado por defecto. */
    val adminNoStock: Boolean = false,
    // Tipo de negocio y módulos (las instalaciones anteriores quedan con todo encendido)
    val businessType: String = "",
    val modTaller: Boolean = true,
    /** Centro de masajes: paquetes de sesiones, uso con ticket y notas de salud. */
    val modSpa: Boolean = false,
    /** Cabinas o salas del centro de masajes, separadas por coma. */
    val spaRooms: String = "Cabina 1,Cabina 2,Cabina 3",
    /** Terapeutas y su comisión: "Ana:30;Carlos:25". Vacío = los usuarios activos. */
    val spaTherapists: String = "",
    /** Horario del centro ("09:00" a "19:00"; vacío = sin límite) y minutos entre citas para preparar la cabina. */
    val spaOpen: String = "",
    val spaClose: String = "",
    val spaBuffer: Int = 0,
    /** Ya pasó por "Prepara tu centro" (o lo hizo a mano). */
    val spaSetupDone: Boolean = false,
    /** Lavadero de vehículos (módulo extra): turnos con ticket, bahías y lavadores. */
    val modCarwash: Boolean = false,
    /** Farmacia: ventas con seguro (ARS), reclamaciones y glosas (1.72). */
    val modInsurance: Boolean = false,
    /** Farmacia: ficha del medicamento, lotes y vencimientos (1.73). */
    val modPharma: Boolean = false,
    /** Farmacia: regente (nombre y exequátur) que sale en el libro de controlados. */
    val regent: String = "",
    /** Farmacia: pantalla para los clientes (ver CustomerTv). Plantilla 1, 2 o 3; videos y fotos; qué sale al lado del video. */
    val tvTemplate: Int = 1,
    val tvMedia: String = "",
    val tvSound: Boolean = false,
    /** Solo video (plantilla 4): el logo y la hora pequeños en la esquina de arriba. */
    val tvCorner: Boolean = false,
    val tvLiveCart: Boolean = true,
    val tvOffers: Boolean = false,
    val tvOfferIds: String = "",
    val tvInsurers: Boolean = true,
    val tvWhatsapp: Boolean = true,
    val tvTurns: Boolean = false,
    /** Letrero de abajo (un mensaje por línea), horario, servicios con precio y farmacéutico de turno. */
    val tvTicker: String = "",
    val tvHours: String = "",
    val tvServices: String = "",
    val tvPharmacist: String = "",
    /**
     * Pantalla para clientes en todos los negocios que venden productos: el tipo de negocio para la TV (vacío = el del
     * negocio), las tarjetas en orden ("OFFERS,PAY,-SCALE"; "-" = apagada; vacío = las sugeridas para el tipo) y lo que
     * se escribe en cada tarjeta y los productos de "Precios a la vista" (JSON de CustomerTv.Extra).
     */
    val tvKind: String = "",
    val tvCards: String = "",
    val tvExtra: String = "",
    /** Código de 4 dígitos para abrirla en la TV y su clave (los pone la nube; vacíos = apagada). */
    val tvCode: String = "",
    val tvKey: String = "",
    /** Bahías del lavadero (cuántos vehículos se lavan a la vez). */
    val washBays: Int = 2,
    /** Lavadores y su comisión, como los terapeutas: "Pedro:20;Luis:20". */
    val washers: String = "",
    /** Ya pasó por "Prepara tu lavadero". */
    val washSetupDone: Boolean = false,
    /** Reservas en línea (lavadero y masajes): la página pública del negocio. */
    val bookingOn: Boolean = false,
    /** El enlace: reservas.facturaprord.online/<bookingSlug>. */
    val bookingSlug: String = "",
    /** Cada reserva espera a que el negocio la confirme (apagado: entran confirmadas). */
    val bookingConfirm: Boolean = false,
    /** Días que se reciben reservas (1 = lunes … 7 = domingo). */
    val bookingDays: String = "1,2,3,4,5,6",
    val bookingOpen: String = "08:00",
    val bookingClose: String = "18:00",
    /** Cada cuántos minutos hay una hora para elegir. */
    val bookingStep: Int = 30,
    /** Lavadero: vehículos con reserva por hora (0 = según las bahías, dejando una libre). */
    val bookingPerHour: Int = 0,
    /** Con cuánto tiempo: desde cuántas horas antes y hasta cuántos días por adelantado. */
    val bookingMinHours: Int = 1,
    val bookingMaxDays: Int = 14,
    /** Servicios que no salen en la página (ids separados por coma). */
    val bookingHidden: String = "",
    /** Reservas vivas por teléfono en un mismo día (contra abusos). */
    val bookingPerPhone: Int = 2,
    /** Enlace de Google Maps para "Cómo llegar". */
    val bookingMapsUrl: String = "",
    /** Lavadero: clave del enlace de la pantalla de turnos para la TV (vacía = apagada). */
    val washScreenKey: String = "",
    /** Lavadero: al marcar un vehículo listo, ofrecer avisarle al cliente por WhatsApp. */
    val washNotifyReady: Boolean = true,
    /** Lavadero: sellos de fidelidad, cada cuántos lavados uno es gratis (0 = apagado). */
    val washStampsEvery: Int = 0,
    /** Mensaje de WhatsApp para avisar la renovación de una membresía (vacío = el de siempre). */
    val washRenewMsg: String = "",
    /** Reportes DGII: tipos de gasto del 606 por suplidor y por línea, e ITBIS escritos a mano. */
    val dgii606: String = "",
    /** Cobros en línea: cuentas conectadas (las pone la nube; sin claves), práctica y depósito de las reservas. */
    val payAccounts: String = "",
    val payPractice: Boolean = false,
    val payDeposit: Boolean = false,
    val payDepositProvider: String = "PRACTICE",
    val payDepositPct: Int = 30,
    val payDepositMin: Long = 30_000,
    val payCancelHours: Int = 2,
    /** Enlaces de pago por WhatsApp: encendidos y con qué proveedor se cobran. */
    val payLink: Boolean = false,
    val payLinkProvider: String = "PRACTICE",
    /** PayPal: tasa del dólar del negocio (centavos de RD$ por US$1) y si se ofrece en los depósitos y en los enlaces. */
    val payPaypalRate: Long = 0,
    val payDepositPaypal: Boolean = false,
    val payLinkPaypal: Boolean = false,
    /** Membresías que se cobran solas con la tarjeta que guardó el cliente (apagado hasta que el dueño lo encienda). */
    val payAutoMembers: Boolean = false,
    /** Báscula: leer etiquetas de peso variable en la caja; con qué empiezan, qué traen (WEIGHT/PRICE), largo del código, unidad y decimales. */
    /** Contabilidad: categorías de gastos (separadas por ;) y correo del contador. */
    val expenseCats: String = "Alquiler;Luz, agua e internet;Nómina y comisiones;Transporte;Mantenimiento;Publicidad;Otros",
    val accountantEmail: String = "",
    /**
     * Cierre del año (68): lo que tenía el negocio al empezar cada año ("2026:14000000", en centavos; un año que no está =
     * no se escribió y el balance lo calcula), si declara como persona física (IR1) o empresa (IR2) y los anticipos del
     * ISR ya pagados de cada año ("2026:150000").
     */
    val openingCapital: String = "",
    val taxpayerKind: String = "IR1",
    val taxAdvances: String = "",
    /** Regalía pascual: salario mínimo que le aplica al negocio (para el tope de 5), si se cuentan las comisiones y el aviso del 10 de diciembre. */
    val minWage: Long = 0,
    /** Nómina: tasas de la TSS, topes y escala del ISR (JSON de PayrollRates; vacío = las de siempre). */
    val payrollRates: String = "",
    val bonusCommissions: Boolean = false,
    val bonusReminder: Boolean = true,
    val scaleOn: Boolean = false,
    val scalePrefixes: String = "20",
    val scaleMode: String = "WEIGHT",
    val scaleCodeLen: Int = 5,
    val scaleUnit: String = "lb",
    val scaleDecimals: Int = 3,
    /** Enviar a la báscula de etiquetas (62): aviso en Inicio cuando cambia el precio de un producto por peso ya enviado. */
    val scaleAlertOn: Boolean = true,
    /** La IP de la báscula de etiquetas en la red del local (vacía = se usa el archivo para MKPLU). */
    val scaleIp: String = "",
    /** De este equipo: al cambiar el precio o el nombre de un producto por peso, se manda solo a la báscula (sin preguntar). */
    val scaleAutoSend: Boolean = false,
    /** De este equipo: cuántas letras del nombre caben en la etiqueta de la báscula (de 8 a 36; ver [Txp.nameMax]). */
    val scaleNameMax: Int = Txp.NAME_MAX,
    /** Báscula conectada a la caja (1.69), propia de este equipo: puerto, idioma, velocidad, formato y unidad. */
    val liveScaleOn: Boolean = false,
    val liveScalePort: String = "",
    val liveScalePortName: String = "",
    val liveScaleProto: String = "TOLEDO",
    val liveScaleBaud: Int = 9600,
    val liveScaleFormat: String = "7E1",
    val liveScaleUnit: String = "lb",
    /** Decimales cuando la báscula manda el peso sin punto (0 = según la unidad: libras 2, kilos 3). */
    val liveScaleDecimals: Int = 0,
    /**
     * Cómo está conectada la báscula de este equipo: USB, SERIAL (cable serie / COM), BT (Bluetooth), NET (en la red)
     * o KEYB (escribe como teclado). Vacío en los equipos de antes = cable serie.
     */
    val liveScaleLink: String = "",
    /** Báscula en la red: dirección y puerto ("192.168.1.50:4001"). */
    val liveScaleNet: String = "",
    /** Tara (envase) por defecto, en la unidad de la báscula: se le quita a los productos que no tienen la suya. */
    val liveScaleTare: Double = 0.0,
    /** Mostrar el peso arriba en la pantalla de vender (la franja con Tara y Cero y los "Pesables"). */
    val liveScaleBar: Boolean = true,
    /** Mostrar el peso en la TV del cliente (junto con su compra en vivo). */
    val liveScaleTv: Boolean = false,
    /** Lavadero: lo más que cubre el lavado gratis (centavos; 0 = el servicio completo). */
    val washStampCap: Long = 0,
    // Vender y cobrar en caja (vendedor y cajero separados). Apagado: todo sigue como siempre.
    val ordersOn: Boolean = false,
    /** La mercancía del pedido queda apartada mientras el cliente paga. */
    val orderReserve: Boolean = true,
    /** El pedido vence en (minutos; 0 = nunca; -1 = al cerrar el día). Ver Orders.expiryOptions. */
    val orderExpiry: Int = 120,
    /** Si la caja puede cambiar precios del pedido: YES, PIN (con el PIN de un administrador) o NO. */
    val orderPrices: String = "PIN",
    /** Despacho: los pedidos pagados quedan "Por entregar" hasta que alguien los entrega. */
    val orderDispatch: Boolean = false,
    /** Llamar el pedido en la TV de los clientes al enviarlo a la caja. */
    val orderTvCall: Boolean = false,
    /** Lo que hace cada equipo (vende, cobra, entrega): lista en JSON (ver Orders.stations). */
    val orderStations: String = "",
    // Áreas del negocio (colmado y ferretería en el mismo local, un solo RNC). Apagado: todo sigue como siempre.
    val areasOn: Boolean = false,
    /** Nombre del área en el ticket, debajo del nombre del negocio. */
    val areaTicket: Boolean = true,
    /** Cada caja vende solo su área: en un equipo de un área no se agregan productos de otra. */
    val areaDeviceOnly: Boolean = false,
    /** Cada empleado ve solo su área (Vender, productos y reportes). El administrador ve todo. */
    val areaUserOnly: Boolean = false,
    /** "Productos sin área van a": el área de los productos (y ventas viejas) sin área. 0 = la primera. */
    val areaDefault: Long = 0,
    /** El área que usa cada equipo: lista en JSON (ver Areas.devices). */
    val areaDevices: String = "",
    // ---------- Entrar mercancía desde la factura (61) ----------
    /** Margen (sobre el costo, en %) del precio que se sugiere a los productos nuevos. */
    val ecfNewMargin: Int = 30,
    /** Si el costo subió, se sugiere subir el precio para ganar el mismo porcentaje que antes. */
    val ecfKeepMargin: Boolean = true,
    // ---------- Modo ponchador (60) ----------
    /** Cómo ponchan en los ponchadores: con su PIN de ponchar (4 números) y/o con su carnet con QR. */
    val punchPinOn: Boolean = true,
    val punchQrOn: Boolean = true,
    /** Foto obligatoria al ponchar (contra el "ponchar por otro"): sin foto no se anota, salvo con permiso del administrador. */
    val punchPhoto: Boolean = true,
    /** Llave con que se firman los carnets (la pone el equipo principal o la nube; nunca llega al celular personal). */
    val punchKey: String = "",
    /** Equipos encendidos como ponchador: {"id del equipo": "nombre del ponchador"} (lo cambia [Op.SetPonchador]). */
    val ponchadores: String = "",
    /** Este equipo está en modo ponchador (de este equipo; se sale con el PIN de un administrador). */
    val kioskOn: Boolean = false,
    /** En la pantalla del ponchador: "Hoy en el trabajo" (de este equipo). */
    val kioskShowWorking: Boolean = true,
    /** Pantalla para clientes: el área que muestra (0 = todo el negocio). */
    val tvArea: Long = 0,
    val modImei: Boolean = true,
    val modVariants: Boolean = true,
    val modQuotes: Boolean = true,
    val modLabels: Boolean = true,
    /** Catálogo Vitrina: los productos nuevos con código de barras comparten código, nombre y foto (nunca precios). */
    val shareCatalog: Boolean = true,
    /** Puntos para clientes (74): la configuración en una sola clave (ver Loyalty.Config). Vacío = apagado. */
    val loyalty: String = "",
    // Seguridad
    /** Minutos sin uso para bloquear (0 = nunca). Solo aplica con usuarios. */
    val lockMinutes: Int = 5,
    /** Cierre de caja a ciegas: quien no es administrador cuenta antes de ver lo esperado. */
    val blindClose: Boolean = true,
    /** Diferencia de caja (en centavos) a partir de la cual se pide un administrador. */
    val cashDiffLimit: Long = 10000,
    /** Días máximos para devolver una venta sin autorización. */
    val returnMaxDays: Int = 30,
    /** Cambiar por otro producto (84): a los cuántos días vence el vale de cambio (0 = no vence). */
    val changeVoucherDays: Int = ChangeVouchers.DEFAULT_DAYS,
    /** Venta al por mayor (85): encendida (apagada por defecto: así nada cambia en ningún lado). */
    val wholesaleOn: Boolean = false,
    /** Venta al por mayor: el precio por mayor es el precio normal menos este por ciento (1 a 90). */
    val wholesalePct: Int = Wholesale.DEFAULT_PCT,
    /** Venta al por mayor: de cuánto en cuánto se redondea el precio por mayor, en pesos (1 = al peso, 5 o 10). */
    val wholesaleRound: Int = 1,
    /** Monto (centavos) de una devolución o merma a partir del cual se pide un administrador. */
    val approvalAmount: Long = 500000,
    // ---------- Carnet de permisos (87) ----------
    /** Usar carnets para autorizar (apagado por defecto: el PIN sigue igual). Lo cambia [Op.SetStaffCards]. */
    val staffCardOn: Boolean = false,
    /** Las acciones que piden carnet y PIN del dueño del carnet (claves de [AuthAction] separadas por coma; "-" = ninguna). */
    val staffCardPinActions: String = "",
    /** Llave con que se firman los carnets (la pone quien aplica las operaciones; no se muestra ni llega al celular personal). */
    val staffCardKey: String = "",
    /** Los 4 números del negocio que van en el carnet (para decir "es de otro negocio"; no es secreto). */
    val staffCardTag: String = "",
    // Facturación electrónica (e-CF)
    val fiscalEnabled: Boolean = false,
    val fiscalEnv: String = "TEST",
    val fiscalKind: String = "JURIDICA",
    val fiscalRnc: String = "",
    val fiscalName: String = "",
    val fiscalTradeName: String = "",
    val fiscalAddress: String = "",
    val fiscalPhone: String = "",
    val fiscalEmail: String = "",
    val fiscalSteps: String = "",
    val fiscalBlockSize: Int = 50,
    /** Ventas a crédito: plazo de pago por defecto, en días. */
    val creditDays: Int = 30,
    val fiscalCertOnClients: Boolean = false,
    /** Certificado guardado en la nube (2.4): resumen para mostrarlo en los equipos (ver CloudCert). */
    val fiscalCloudCert: String = "",
    /** Equipos que guardan una copia del certificado de la nube para firmar sin internet (ver CloudCert.copies). */
    val fiscalCertCopies: String = "",
    val whatsappCountry: String = "1",
    val repairTerms: String = "Presente este comprobante para retirar su equipo. No nos hacemos responsables por la información guardada en el equipo.",
    /** Consulta en línea del estado de cada orden (enlace del WhatsApp y QR del recibo). Solo en la nube. */
    val repairOnline: Boolean = true,
    /** Llave con que se firman los enlaces de las órdenes (la crea solo la nube; ver RepairLink). */
    val repairKey: String = "",
    /** Puntos de "Cómo llega el equipo" y accesorios que el taller agregó con "+ Otro" para los próximos equipos (uno por línea). */
    val repairCustomChecks: String = "",
    val repairCustomAccessories: String = "",
    /** Novedad al cliente: "Recordar enviar novedad después de" (días; 0 = Nunca) y los mensajes rápidos (uno por línea; vacío = los de fábrica). */
    val repairNewsDays: Int = RepairNews.DEFAULT_REMIND_DAYS,
    val repairNewsQuick: String = "",
    // Etiquetas (propias de cada equipo, según su etiquetadora)
    val labelTemplate: String = "PRICE_QR",
    val labelW: Float = 50f,
    val labelH: Float = 30f,
    val labelShowName: Boolean = true,
    val labelShowPrice: Boolean = true,
    val labelShowCode: Boolean = true,
    val labelShowStore: Boolean = true,
    val labelOutput: String = "roll",
    val labelSheet: Int = 0,
    val labelAskOnSave: Boolean = true,
    // Etiquetadora de este equipo
    val labelPrinterId: String = "",
    val labelPrinterName: String = "",
    /** Cómo se conecta la etiquetadora ([PrinterLink]). Vacío: lo dice [labelPrinterId]. */
    val labelPrinterLink: String = "",
    val labelLanguage: String = "TSPL",
    val labelDpi: Int = 203,
    val labelGap: Float = 2f,
    val labelDarkness: Int = 8,
    val labelOffX: Float = 0f,
    val labelOffY: Float = 0f,
    /** Tema de este equipo (2.5): SYSTEM (sigue al sistema), LIGHT u DARK. */
    val themeMode: String = "SYSTEM",
    /** Vista de los productos en Vender de este equipo (2.6): GRID (cuadrícula con fotos) o LIST (lista). */
    val posView: String = "GRID",
    /**
     * Pantalla táctil de esta computadora: AUTO (si Windows dice que tiene), ON u OFF. Encendido, arrastrar con el dedo
     * (o con el mouse) desliza las listas y los menús.
     */
    val touchMode: String = "AUTO",
    /**
     * Diseños de temporada en la caja: en fechas especiales (Navidad, Día de las Madres…) el carrito de Vender se viste
     * con el diseño que programa Vitrina POS y se quita solo al terminar. Del negocio (todas las cajas).
     */
    val seasonDesigns: Boolean = true,
    /** Pedidos a domicilio (77): el módulo (de entrada en el colmado y el supermercado; ver [BusinessType.delivery]). */
    val modDelivery: Boolean = false,
    /** Lo que se cobra de envío si el pedido no tiene zona (centavos). */
    val deliveryFee: Long = Delivery.DEFAULT_FEE,
    /** Zonas con su envío: "Los Mina:10000;Villa Duarte:15000" (centavos; ver [Delivery.zones]). Vacío = un solo precio. */
    val deliveryZones: String = "",
    /** Si el envío lleva ITBIS (es un servicio: como los demás servicios, de entrada sí). */
    val deliveryFeeTaxable: Boolean = true,
    /**
     * Envases retornables (74): el módulo. De entrada en el colmado y el supermercado ([BusinessType.envases]); sin guardar,
     * como lo dice [ExtraModules.missingDefault]. Con envases creados se ven aunque esté apagado (lo que se usa nunca se esconde).
     */
    val modEnvases: Boolean = true,
    /** Promociones de supermercado (77): el módulo (de entrada en el colmado, el supermercado y la ferretería). */
    val modPromos: Boolean = true,
    /** Recetas y producción (79): el módulo (de entrada en el supermercado). */
    val modRecipes: Boolean = true,
    /**
     * El tipo de negocio ya se eligió con los módulos de envases, promociones y recetas (al crear el negocio o al cambiar el
     * tipo). Antes de eso (los negocios que ya trabajaban), lo que no está guardado queda apagado: ver [ExtraModules.missingDefault].
     */
    val extraModsSet: Boolean = false,
    /** Vitrina Pedidos (81): todo lo de "Vender en la app" en JSON (ver [ShopConfig] y [Shop.config]). */
    val shopConfig: String = "",
    /** Catálogo en línea: la página …/c/<enlace> con los productos, en JSON (ver [OnlineCatalogConfig] y [OnlineCatalog.config]). */
    val catalogConfig: String = "",
) {
    val labelPrinter: com.vitrinapos.labels.LabelPrinterConfig
        get() = com.vitrinapos.labels.LabelPrinterConfig(
            language = runCatching { com.vitrinapos.labels.LabelLanguage.valueOf(labelLanguage) }.getOrDefault(com.vitrinapos.labels.LabelLanguage.TSPL),
            dpi = labelDpi, gapMm = labelGap, darkness = labelDarkness, offsetXmm = labelOffX, offsetYmm = labelOffY,
        )

    val labelOptions: com.vitrinapos.labels.LabelOptions
        get() = com.vitrinapos.labels.LabelOptions(
            template = runCatching { com.vitrinapos.labels.LabelTemplate.valueOf(labelTemplate) }.getOrDefault(com.vitrinapos.labels.LabelTemplate.PRICE_QR),
            widthMm = com.vitrinapos.labels.LabelLimits.clampW(labelW),
            heightMm = com.vitrinapos.labels.LabelLimits.clampH(labelH),
            showName = labelShowName, showPrice = labelShowPrice, showCode = labelShowCode, showStore = labelShowStore,
        )

    fun withLabelOptions(o: com.vitrinapos.labels.LabelOptions) = copy(
        labelTemplate = o.template.name, labelW = o.widthMm, labelH = o.heightMm,
        labelShowName = o.showName, labelShowPrice = o.showPrice, labelShowCode = o.showCode, labelShowStore = o.showStore,
    )

    val ticketChars: Int get() = if (paperWidthMm <= 58) 32 else 48

    fun toMap(): Map<String, String> = mapOf(
        "businessName" to businessName,
        "businessTagline" to businessTagline,
        "address" to address,
        "phone" to phone,
        "taxId" to taxId,
        "logoPath" to (logoPath ?: ""),
        "currencySymbol" to currencySymbol,
        "taxName" to taxName,
        "taxRate" to taxRate.toString(),
        "pricesIncludeTax" to pricesIncludeTax.toString(),
        "paperWidthMm" to paperWidthMm.toString(),
        "printerId" to printerId,
        "printerName" to printerName,
        "printerLink" to printerLink,
        "ticketFooter" to ticketFooter,
        "ticketAscii" to ticketAscii.toString(),
        "ticketDesign" to ticketDesign,
        "ticketQrLink" to ticketQrLink,
        "ticketLogo" to ticketLogo.toString(),
        "ticketBarcode" to ticketBarcode.toString(),
        "autoPrint" to autoPrint.toString(),
        "openDrawer" to openDrawer.toString(),
        "quoteValidDays" to quoteValidDays.toString(),
        "quoteTerms" to quoteTerms,
        "sellerName" to sellerName,
        "pin" to pin,
        "lastBackupAt" to lastBackupAt.toString(),
        "onboarded" to onboarded.toString(),
        "businessType" to businessType,
        "modTaller" to modTaller.toString(),
        "modSpa" to modSpa.toString(),
        "spaRooms" to spaRooms,
        "spaTherapists" to spaTherapists,
        "spaOpen" to spaOpen,
        "spaClose" to spaClose,
        "spaBuffer" to spaBuffer.toString(),
        "spaSetupDone" to spaSetupDone.toString(),
        "modCarwash" to modCarwash.toString(),
        "modInsurance" to modInsurance.toString(),
        "modPharma" to modPharma.toString(),
        "regent" to regent,
        "tvTemplate" to tvTemplate.toString(),
        "tvMedia" to tvMedia,
        "tvSound" to tvSound.toString(),
        "tvCorner" to tvCorner.toString(),
        "tvLiveCart" to tvLiveCart.toString(),
        "tvOffers" to tvOffers.toString(),
        "tvOfferIds" to tvOfferIds,
        "tvInsurers" to tvInsurers.toString(),
        "tvWhatsapp" to tvWhatsapp.toString(),
        "tvTurns" to tvTurns.toString(),
        "tvTicker" to tvTicker,
        "tvHours" to tvHours,
        "tvServices" to tvServices,
        "tvPharmacist" to tvPharmacist,
        "tvKind" to tvKind,
        "tvCards" to tvCards,
        "tvExtra" to tvExtra,
        "tvCode" to tvCode,
        "tvKey" to tvKey,
        "washBays" to washBays.toString(),
        "washers" to washers,
        "washSetupDone" to washSetupDone.toString(),
        "bookingOn" to bookingOn.toString(),
        "bookingSlug" to bookingSlug,
        "bookingConfirm" to bookingConfirm.toString(),
        "bookingDays" to bookingDays,
        "bookingOpen" to bookingOpen,
        "bookingClose" to bookingClose,
        "bookingStep" to bookingStep.toString(),
        "bookingPerHour" to bookingPerHour.toString(),
        "bookingMinHours" to bookingMinHours.toString(),
        "bookingMaxDays" to bookingMaxDays.toString(),
        "bookingHidden" to bookingHidden,
        "bookingPerPhone" to bookingPerPhone.toString(),
        "bookingMapsUrl" to bookingMapsUrl,
        "washScreenKey" to washScreenKey,
        "washNotifyReady" to washNotifyReady.toString(),
        "washStampsEvery" to washStampsEvery.toString(),
        "washRenewMsg" to washRenewMsg,
        "dgii606" to dgii606,
        "payAccounts" to payAccounts,
        "payPractice" to payPractice.toString(),
        "payDeposit" to payDeposit.toString(),
        "payDepositProvider" to payDepositProvider,
        "payDepositPct" to payDepositPct.toString(),
        "payDepositMin" to payDepositMin.toString(),
        "payCancelHours" to payCancelHours.toString(),
        "payLink" to payLink.toString(),
        "payLinkProvider" to payLinkProvider,
        "payPaypalRate" to payPaypalRate.toString(),
        "payDepositPaypal" to payDepositPaypal.toString(),
        "payLinkPaypal" to payLinkPaypal.toString(),
        "payAutoMembers" to payAutoMembers.toString(),
        "expenseCats" to expenseCats,
        "accountantEmail" to accountantEmail,
        "openingCapital" to openingCapital,
        "taxpayerKind" to taxpayerKind,
        "taxAdvances" to taxAdvances,
        "minWage" to minWage.toString(),
        "payrollRates" to payrollRates,
        "bonusCommissions" to bonusCommissions.toString(),
        "bonusReminder" to bonusReminder.toString(),
        "scaleOn" to scaleOn.toString(),
        "scalePrefixes" to scalePrefixes,
        "scaleMode" to scaleMode,
        "scaleCodeLen" to scaleCodeLen.toString(),
        "scaleUnit" to scaleUnit,
        "scaleDecimals" to scaleDecimals.toString(),
        "scaleAlertOn" to scaleAlertOn.toString(),
        "scaleIp" to scaleIp,
        "scaleAutoSend" to scaleAutoSend.toString(),
        "scaleNameMax" to scaleNameMax.toString(),
        "liveScaleOn" to liveScaleOn.toString(),
        "liveScalePort" to liveScalePort,
        "liveScalePortName" to liveScalePortName,
        "liveScaleProto" to liveScaleProto,
        "liveScaleBaud" to liveScaleBaud.toString(),
        "liveScaleFormat" to liveScaleFormat,
        "liveScaleUnit" to liveScaleUnit,
        "liveScaleDecimals" to liveScaleDecimals.toString(),
        "liveScaleLink" to liveScaleLink,
        "liveScaleNet" to liveScaleNet,
        "liveScaleTare" to liveScaleTare.toString(),
        "liveScaleBar" to liveScaleBar.toString(),
        "liveScaleTv" to liveScaleTv.toString(),
        "washStampCap" to washStampCap.toString(),
        "ordersOn" to ordersOn.toString(),
        "orderReserve" to orderReserve.toString(),
        "orderExpiry" to orderExpiry.toString(),
        "orderPrices" to orderPrices,
        "orderDispatch" to orderDispatch.toString(),
        "orderTvCall" to orderTvCall.toString(),
        "orderStations" to orderStations,
        "areasOn" to areasOn.toString(),
        "areaTicket" to areaTicket.toString(),
        "areaDeviceOnly" to areaDeviceOnly.toString(),
        "areaUserOnly" to areaUserOnly.toString(),
        "areaDefault" to areaDefault.toString(),
        "areaDevices" to areaDevices,
        "ecfNewMargin" to ecfNewMargin.toString(),
        "ecfKeepMargin" to ecfKeepMargin.toString(),
        "punchPinOn" to punchPinOn.toString(),
        "punchQrOn" to punchQrOn.toString(),
        "punchPhoto" to punchPhoto.toString(),
        "punchKey" to punchKey,
        "ponchadores" to ponchadores,
        "kioskOn" to kioskOn.toString(),
        "kioskShowWorking" to kioskShowWorking.toString(),
        "tvArea" to tvArea.toString(),
        "modImei" to modImei.toString(),
        "modVariants" to modVariants.toString(),
        "modQuotes" to modQuotes.toString(),
        "modLabels" to modLabels.toString(),
        "shareCatalog" to shareCatalog.toString(),
        "loyalty" to loyalty,
        "lockMinutes" to lockMinutes.toString(),
        "blindClose" to blindClose.toString(),
        "cashDiffLimit" to cashDiffLimit.toString(),
        "returnMaxDays" to returnMaxDays.toString(),
        "changeVoucherDays" to changeVoucherDays.toString(),
        "wholesaleOn" to wholesaleOn.toString(),
        "wholesalePct" to wholesalePct.toString(),
        "wholesaleRound" to wholesaleRound.toString(),
        "approvalAmount" to approvalAmount.toString(),
        "staffCardOn" to staffCardOn.toString(),
        "staffCardPinActions" to staffCardPinActions,
        "staffCardKey" to staffCardKey,
        "staffCardTag" to staffCardTag,
        "repairDiagnosisFee" to repairDiagnosisFee.toString(),
        "repairWarrantyDays" to repairWarrantyDays.toString(),
        "repairAbandonDays" to repairAbandonDays.toString(),
        "repairTerms" to repairTerms,
        "repairOnline" to repairOnline.toString(),
        "repairKey" to repairKey,
        "repairCustomChecks" to repairCustomChecks,
        "repairCustomAccessories" to repairCustomAccessories,
        "repairNewsDays" to repairNewsDays.toString(),
        "repairNewsQuick" to repairNewsQuick,
        "repairStatuses" to repairStatuses,
        "requireCash" to requireCash.toString(),
        "maxDiscountPct" to maxDiscountPct.toString(),
        "adminNoStock" to adminNoStock.toString(),
        "fiscalEnabled" to fiscalEnabled.toString(),
        "fiscalEnv" to fiscalEnv,
        "fiscalKind" to fiscalKind,
        "fiscalRnc" to fiscalRnc,
        "fiscalName" to fiscalName,
        "fiscalTradeName" to fiscalTradeName,
        "fiscalAddress" to fiscalAddress,
        "fiscalPhone" to fiscalPhone,
        "fiscalEmail" to fiscalEmail,
        "fiscalSteps" to fiscalSteps,
        "fiscalBlockSize" to fiscalBlockSize.toString(),
        "creditDays" to creditDays.toString(),
        "fiscalCertOnClients" to fiscalCertOnClients.toString(),
        "fiscalCloudCert" to fiscalCloudCert,
        "fiscalCertCopies" to fiscalCertCopies,
        "whatsappCountry" to whatsappCountry,
        "labelTemplate" to labelTemplate,
        "labelW" to labelW.toString(),
        "labelH" to labelH.toString(),
        "labelShowName" to labelShowName.toString(),
        "labelShowPrice" to labelShowPrice.toString(),
        "labelShowCode" to labelShowCode.toString(),
        "labelShowStore" to labelShowStore.toString(),
        "labelOutput" to labelOutput,
        "labelSheet" to labelSheet.toString(),
        "labelAskOnSave" to labelAskOnSave.toString(),
        "labelPrinterId" to labelPrinterId,
        "labelPrinterName" to labelPrinterName,
        "labelPrinterLink" to labelPrinterLink,
        "labelLanguage" to labelLanguage,
        "labelDpi" to labelDpi.toString(),
        "labelGap" to labelGap.toString(),
        "labelDarkness" to labelDarkness.toString(),
        "labelOffX" to labelOffX.toString(),
        "labelOffY" to labelOffY.toString(),
        "themeMode" to themeMode,
        "posView" to posView,
        "touchMode" to touchMode,
        "seasonDesigns" to seasonDesigns.toString(),
        "modDelivery" to modDelivery.toString(),
        "modEnvases" to modEnvases.toString(),
        "modPromos" to modPromos.toString(),
        "modRecipes" to modRecipes.toString(),
        "extraModsSet" to extraModsSet.toString(),
        "deliveryFee" to deliveryFee.toString(),
        "deliveryZones" to deliveryZones,
        "deliveryFeeTaxable" to deliveryFeeTaxable.toString(),
        "shopConfig" to shopConfig,
        "catalogConfig" to catalogConfig,
    )

    companion object {
        /** Lo que guarda quien recibe equipos en el taller sin permiso de Configuración: los "+ Otro" que se recuerdan. */
        val WORKSHOP_KEYS = setOf("repairCustomChecks", "repairCustomAccessories")
        /** Cierre del año: lo que anota quien lleva la contabilidad (sin ser de Configuración). */
        val YEAR_END_KEYS = setOf("openingCapital", "taxpayerKind", "taxAdvances")

        /** Los diseños del ticket, en el orden de la galería (los nombres que se guardan en "ticketDesign"). */
        val TICKET_DESIGNS = listOf("MODERN", "CLASSIC", "DASHED", "COMPACT", "BOXED", "ELEGANT", "LARGE", "MINIMAL", "SAVINGS", "SOCIAL",
            "DETAILED", "INVOICE", "DOTTED", "MARKET", "LIGHT")

        /** El diseño guardado; si se guardó con su nombre ("Ordenado", "Moderno"), el de ese nombre. Null = el de siempre. */
        fun designKey(v: String?): String? = when (v?.trim()?.lowercase()) {
            null, "" -> null
            "ordenado" -> "CLASSIC"
            "moderno" -> "MODERN"
            else -> v.trim().uppercase().takeIf { it in TICKET_DESIGNS }
        }

        /** Ajustes propios de cada equipo: no se comparten por la red. */
        val LOCAL_KEYS = setOf(
            "printerId", "printerName", "printerLink", "paperWidthMm", "ticketAscii", "autoPrint", "openDrawer",
            "labelTemplate", "labelW", "labelH", "labelShowName", "labelShowPrice", "labelShowCode", "labelShowStore",
            "labelOutput", "labelSheet", "labelAskOnSave",
            "labelPrinterId", "labelPrinterName", "labelPrinterLink", "labelLanguage", "labelDpi", "labelGap", "labelDarkness", "labelOffX", "labelOffY",
            "themeMode", "posView", "touchMode",
            "liveScaleOn", "liveScalePort", "liveScalePortName", "liveScaleProto", "liveScaleBaud", "liveScaleFormat", "liveScaleUnit", "liveScaleDecimals",
            "liveScaleLink", "liveScaleNet", "liveScaleTare", "liveScaleBar", "liveScaleTv",
            // Báscula de etiquetas: mandar sola al cambiar un precio y las letras del nombre que caben en su etiqueta.
            "scaleAutoSend", "scaleNameMax",
            // Modo ponchador (60): si este equipo está de ponchador y si muestra quién está trabajando.
            "kioskOn", "kioskShowWorking",
        )

        /**
         * La conexión guardada; en una configuración de antes (sin ella), la que dice el id si la dice (red o USB).
         * Una impresora de antes sin prefijo queda en "": es la instalada en la computadora o la Bluetooth del celular.
         */
        private fun linkOf(stored: String?, printerId: String): String =
            stored?.takeIf { it.isNotBlank() }
                ?: if (printerId.startsWith(PrinterLink.NET_PREFIX) || printerId.startsWith(PrinterLink.USB_PREFIX)) PrinterLink.of(printerId, true) else ""

        fun fromMap(m: Map<String, String>): AppSettings {
            val d = AppSettings()
            fun s(k: String, def: String) = m[k] ?: def
            fun b(k: String, def: Boolean) = m[k]?.toBooleanStrictOrNull() ?: def
            fun i(k: String, def: Int) = m[k]?.toIntOrNull() ?: def
            fun l(k: String, def: Long) = m[k]?.toLongOrNull() ?: def
            return AppSettings(
                businessName = s("businessName", d.businessName),
                businessTagline = s("businessTagline", d.businessTagline),
                address = s("address", d.address),
                phone = s("phone", d.phone),
                taxId = s("taxId", d.taxId),
                logoPath = m["logoPath"]?.takeIf { it.isNotBlank() },
                currencySymbol = s("currencySymbol", d.currencySymbol),
                taxName = s("taxName", d.taxName),
                taxRate = m["taxRate"]?.toDoubleOrNull() ?: d.taxRate,
                pricesIncludeTax = b("pricesIncludeTax", d.pricesIncludeTax),
                paperWidthMm = i("paperWidthMm", d.paperWidthMm),
                printerId = s("printerId", d.printerId),
                printerName = s("printerName", d.printerName),
                printerLink = linkOf(m["printerLink"], m["printerId"].orEmpty()),
                ticketFooter = s("ticketFooter", d.ticketFooter),
                ticketAscii = b("ticketAscii", d.ticketAscii),
                ticketDesign = designKey(m["ticketDesign"]) ?: d.ticketDesign,
                ticketQrLink = s("ticketQrLink", d.ticketQrLink),
                ticketLogo = b("ticketLogo", d.ticketLogo),
                ticketBarcode = b("ticketBarcode", d.ticketBarcode),
                autoPrint = b("autoPrint", d.autoPrint),
                openDrawer = b("openDrawer", d.openDrawer),
                quoteValidDays = i("quoteValidDays", d.quoteValidDays),
                quoteTerms = s("quoteTerms", d.quoteTerms),
                sellerName = s("sellerName", d.sellerName),
                pin = s("pin", d.pin),
                lastBackupAt = m["lastBackupAt"]?.toLongOrNull() ?: 0,
                onboarded = b("onboarded", d.onboarded),
                repairDiagnosisFee = m["repairDiagnosisFee"]?.toLongOrNull() ?: d.repairDiagnosisFee,
                repairWarrantyDays = i("repairWarrantyDays", d.repairWarrantyDays),
                repairAbandonDays = i("repairAbandonDays", d.repairAbandonDays),
                repairTerms = s("repairTerms", d.repairTerms),
                repairOnline = b("repairOnline", d.repairOnline),
                repairKey = s("repairKey", d.repairKey),
                repairCustomChecks = s("repairCustomChecks", d.repairCustomChecks),
                repairCustomAccessories = s("repairCustomAccessories", d.repairCustomAccessories),
                repairNewsDays = i("repairNewsDays", d.repairNewsDays),
                repairNewsQuick = s("repairNewsQuick", d.repairNewsQuick),
                repairStatuses = m["repairStatuses"] ?: d.repairStatuses,
                requireCash = b("requireCash", d.requireCash),
                maxDiscountPct = i("maxDiscountPct", d.maxDiscountPct),
                adminNoStock = b("adminNoStock", d.adminNoStock),
                businessType = s("businessType", d.businessType),
                modTaller = b("modTaller", d.modTaller),
                modSpa = b("modSpa", d.modSpa),
                spaRooms = m["spaRooms"] ?: d.spaRooms,
                spaTherapists = m["spaTherapists"] ?: d.spaTherapists,
                spaOpen = m["spaOpen"] ?: d.spaOpen,
                spaClose = m["spaClose"] ?: d.spaClose,
                spaBuffer = i("spaBuffer", d.spaBuffer).coerceIn(0, 60),
                spaSetupDone = b("spaSetupDone", d.spaSetupDone),
                modCarwash = b("modCarwash", d.modCarwash),
                modInsurance = b("modInsurance", d.modInsurance),
                modPharma = b("modPharma", d.modPharma),
                regent = m["regent"] ?: d.regent,
                tvTemplate = i("tvTemplate", d.tvTemplate).takeIf { it in 1..CustomerTv.PRICES } ?: d.tvTemplate,
                tvMedia = s("tvMedia", d.tvMedia).take(20_000),
                tvSound = b("tvSound", d.tvSound),
                tvCorner = b("tvCorner", d.tvCorner),
                tvLiveCart = b("tvLiveCart", d.tvLiveCart),
                tvOffers = b("tvOffers", d.tvOffers),
                tvOfferIds = s("tvOfferIds", d.tvOfferIds).take(500),
                tvInsurers = b("tvInsurers", d.tvInsurers),
                tvWhatsapp = b("tvWhatsapp", d.tvWhatsapp),
                tvTurns = b("tvTurns", d.tvTurns),
                tvTicker = s("tvTicker", d.tvTicker).take(3_000),
                tvHours = s("tvHours", d.tvHours).take(500),
                tvServices = s("tvServices", d.tvServices).take(1_500),
                tvPharmacist = s("tvPharmacist", d.tvPharmacist).take(80),
                tvKind = s("tvKind", d.tvKind).take(20),
                tvCards = s("tvCards", d.tvCards).take(500),
                tvExtra = s("tvExtra", d.tvExtra).take(12_000),
                tvCode = s("tvCode", d.tvCode),
                tvKey = s("tvKey", d.tvKey),
                washBays = i("washBays", d.washBays).coerceIn(1, 30),
                washers = m["washers"] ?: d.washers,
                washSetupDone = b("washSetupDone", d.washSetupDone),
                bookingOn = b("bookingOn", d.bookingOn),
                bookingSlug = s("bookingSlug", d.bookingSlug),
                bookingConfirm = b("bookingConfirm", d.bookingConfirm),
                bookingDays = s("bookingDays", d.bookingDays),
                bookingOpen = s("bookingOpen", d.bookingOpen),
                bookingClose = s("bookingClose", d.bookingClose),
                bookingStep = i("bookingStep", d.bookingStep).coerceIn(15, 120),
                bookingPerHour = i("bookingPerHour", d.bookingPerHour).coerceIn(0, 50),
                bookingMinHours = i("bookingMinHours", d.bookingMinHours).coerceIn(0, 72),
                bookingMaxDays = i("bookingMaxDays", d.bookingMaxDays).coerceIn(1, 90),
                bookingHidden = s("bookingHidden", d.bookingHidden),
                bookingPerPhone = i("bookingPerPhone", d.bookingPerPhone).coerceIn(1, 10),
                bookingMapsUrl = s("bookingMapsUrl", d.bookingMapsUrl),
                washScreenKey = s("washScreenKey", d.washScreenKey),
                washNotifyReady = b("washNotifyReady", d.washNotifyReady),
                washStampsEvery = i("washStampsEvery", d.washStampsEvery).coerceIn(0, 50),
                washRenewMsg = s("washRenewMsg", d.washRenewMsg).take(600),
                dgii606 = s("dgii606", d.dgii606).take(60_000),
                payAccounts = s("payAccounts", d.payAccounts).take(500),
                payPractice = b("payPractice", d.payPractice),
                payDeposit = b("payDeposit", d.payDeposit),
                payDepositProvider = s("payDepositProvider", d.payDepositProvider),
                payDepositPct = i("payDepositPct", d.payDepositPct).coerceIn(0, 100),
                payDepositMin = l("payDepositMin", d.payDepositMin).coerceAtLeast(0),
                payCancelHours = i("payCancelHours", d.payCancelHours).coerceIn(0, 72),
                payLink = b("payLink", d.payLink),
                payLinkProvider = s("payLinkProvider", d.payLinkProvider),
                payPaypalRate = l("payPaypalRate", d.payPaypalRate).coerceAtLeast(0),
                payDepositPaypal = b("payDepositPaypal", d.payDepositPaypal),
                payLinkPaypal = b("payLinkPaypal", d.payLinkPaypal),
                payAutoMembers = b("payAutoMembers", d.payAutoMembers),
                expenseCats = s("expenseCats", d.expenseCats).ifBlank { d.expenseCats },
                accountantEmail = s("accountantEmail", d.accountantEmail),
                openingCapital = s("openingCapital", d.openingCapital).take(2000),
                taxpayerKind = s("taxpayerKind", d.taxpayerKind).takeIf { it == YearEnd.PERSON || it == YearEnd.COMPANY } ?: d.taxpayerKind,
                taxAdvances = s("taxAdvances", d.taxAdvances).take(2000),
                minWage = (m["minWage"]?.toLongOrNull() ?: d.minWage).coerceAtLeast(0),
                payrollRates = s("payrollRates", d.payrollRates),
                bonusCommissions = b("bonusCommissions", d.bonusCommissions),
                bonusReminder = b("bonusReminder", d.bonusReminder),
                scaleOn = b("scaleOn", d.scaleOn),
                scalePrefixes = s("scalePrefixes", d.scalePrefixes),
                scaleMode = s("scaleMode", d.scaleMode),
                scaleCodeLen = i("scaleCodeLen", d.scaleCodeLen).coerceIn(4, 6),
                scaleUnit = s("scaleUnit", d.scaleUnit),
                scaleDecimals = i("scaleDecimals", d.scaleDecimals).coerceIn(0, 3),
                scaleAlertOn = b("scaleAlertOn", d.scaleAlertOn),
                scaleIp = s("scaleIp", d.scaleIp).trim(),
                scaleAutoSend = b("scaleAutoSend", d.scaleAutoSend),
                scaleNameMax = i("scaleNameMax", d.scaleNameMax).coerceIn(Txp.NAME_MIN, Txp.NAME_FIELD),
                liveScaleOn = b("liveScaleOn", d.liveScaleOn),
                liveScalePort = s("liveScalePort", d.liveScalePort),
                liveScalePortName = s("liveScalePortName", d.liveScalePortName),
                liveScaleProto = s("liveScaleProto", d.liveScaleProto).takeIf { it in LiveScale.protocols } ?: d.liveScaleProto,
                liveScaleBaud = i("liveScaleBaud", d.liveScaleBaud).takeIf { it in LiveScale.bauds } ?: d.liveScaleBaud,
                liveScaleFormat = s("liveScaleFormat", d.liveScaleFormat).takeIf { it in LiveScale.formats } ?: d.liveScaleFormat,
                liveScaleUnit = s("liveScaleUnit", d.liveScaleUnit).takeIf { it == "lb" || it == "kg" } ?: d.liveScaleUnit,
                liveScaleDecimals = i("liveScaleDecimals", d.liveScaleDecimals).coerceIn(0, 3),
                liveScaleLink = s("liveScaleLink", d.liveScaleLink).takeIf { it.isEmpty() || it in LiveScale.links } ?: d.liveScaleLink,
                liveScaleNet = s("liveScaleNet", d.liveScaleNet).take(120),
                liveScaleTare = m["liveScaleTare"]?.toDoubleOrNull()?.takeIf { it in 0.0..100.0 }?.let { Scale.round3(it) } ?: d.liveScaleTare,
                liveScaleBar = b("liveScaleBar", d.liveScaleBar),
                liveScaleTv = b("liveScaleTv", d.liveScaleTv),
                washStampCap = m["washStampCap"]?.toLongOrNull()?.coerceAtLeast(0) ?: d.washStampCap,
                ordersOn = b("ordersOn", d.ordersOn),
                orderReserve = b("orderReserve", d.orderReserve),
                orderExpiry = i("orderExpiry", d.orderExpiry).takeIf { it in Orders.expiryOptions } ?: d.orderExpiry,
                orderPrices = s("orderPrices", d.orderPrices).takeIf { it in listOf(Orders.PRICES_YES, Orders.PRICES_PIN, Orders.PRICES_NO) } ?: d.orderPrices,
                orderDispatch = b("orderDispatch", d.orderDispatch),
                orderTvCall = b("orderTvCall", d.orderTvCall),
                orderStations = s("orderStations", d.orderStations),
                areasOn = b("areasOn", d.areasOn),
                areaTicket = b("areaTicket", d.areaTicket),
                areaDeviceOnly = b("areaDeviceOnly", d.areaDeviceOnly),
                areaUserOnly = b("areaUserOnly", d.areaUserOnly),
                areaDefault = l("areaDefault", d.areaDefault).coerceAtLeast(0),
                areaDevices = s("areaDevices", d.areaDevices),
                ecfNewMargin = i("ecfNewMargin", d.ecfNewMargin).coerceIn(0, 500),
                ecfKeepMargin = b("ecfKeepMargin", d.ecfKeepMargin),
                punchPinOn = b("punchPinOn", d.punchPinOn),
                punchQrOn = b("punchQrOn", d.punchQrOn),
                punchPhoto = b("punchPhoto", d.punchPhoto),
                punchKey = s("punchKey", d.punchKey),
                ponchadores = s("ponchadores", d.ponchadores),
                kioskOn = b("kioskOn", d.kioskOn),
                kioskShowWorking = b("kioskShowWorking", d.kioskShowWorking),
                tvArea = l("tvArea", d.tvArea).coerceAtLeast(0),
                modImei = b("modImei", d.modImei),
                modVariants = b("modVariants", d.modVariants),
                modQuotes = b("modQuotes", d.modQuotes),
                modLabels = b("modLabels", d.modLabels),
                shareCatalog = b("shareCatalog", d.shareCatalog),
                loyalty = s("loyalty", d.loyalty).take(2_000),
                lockMinutes = i("lockMinutes", d.lockMinutes),
                blindClose = b("blindClose", d.blindClose),
                cashDiffLimit = m["cashDiffLimit"]?.toLongOrNull() ?: d.cashDiffLimit,
                returnMaxDays = i("returnMaxDays", d.returnMaxDays),
                changeVoucherDays = i("changeVoucherDays", d.changeVoucherDays).coerceIn(0, 3650),
                wholesaleOn = b("wholesaleOn", d.wholesaleOn),
                wholesalePct = i("wholesalePct", d.wholesalePct).takeIf { it in 1..Wholesale.MAX_PCT } ?: d.wholesalePct,
                wholesaleRound = i("wholesaleRound", d.wholesaleRound).takeIf { it in Wholesale.ROUNDS } ?: d.wholesaleRound,
                approvalAmount = m["approvalAmount"]?.toLongOrNull() ?: d.approvalAmount,
                staffCardOn = b("staffCardOn", d.staffCardOn),
                staffCardPinActions = s("staffCardPinActions", d.staffCardPinActions),
                staffCardKey = s("staffCardKey", d.staffCardKey),
                staffCardTag = s("staffCardTag", d.staffCardTag),
                fiscalEnabled = b("fiscalEnabled", d.fiscalEnabled),
                fiscalEnv = s("fiscalEnv", d.fiscalEnv),
                fiscalKind = s("fiscalKind", d.fiscalKind),
                fiscalRnc = s("fiscalRnc", d.fiscalRnc),
                fiscalName = s("fiscalName", d.fiscalName),
                fiscalTradeName = s("fiscalTradeName", d.fiscalTradeName),
                fiscalAddress = s("fiscalAddress", d.fiscalAddress),
                fiscalPhone = s("fiscalPhone", d.fiscalPhone),
                fiscalEmail = s("fiscalEmail", d.fiscalEmail),
                fiscalSteps = s("fiscalSteps", d.fiscalSteps),
                fiscalBlockSize = i("fiscalBlockSize", d.fiscalBlockSize),
                creditDays = i("creditDays", d.creditDays),
                fiscalCertOnClients = b("fiscalCertOnClients", d.fiscalCertOnClients),
                fiscalCloudCert = m["fiscalCloudCert"] ?: d.fiscalCloudCert,
                fiscalCertCopies = m["fiscalCertCopies"] ?: d.fiscalCertCopies,
                whatsappCountry = m["whatsappCountry"] ?: d.whatsappCountry,
                labelTemplate = s("labelTemplate", d.labelTemplate),
                labelW = m["labelW"]?.toFloatOrNull() ?: d.labelW,
                labelH = m["labelH"]?.toFloatOrNull() ?: d.labelH,
                labelShowName = b("labelShowName", d.labelShowName),
                labelShowPrice = b("labelShowPrice", d.labelShowPrice),
                labelShowCode = b("labelShowCode", d.labelShowCode),
                labelShowStore = b("labelShowStore", d.labelShowStore),
                labelOutput = s("labelOutput", d.labelOutput),
                labelSheet = i("labelSheet", d.labelSheet),
                labelAskOnSave = b("labelAskOnSave", d.labelAskOnSave),
                labelPrinterId = s("labelPrinterId", d.labelPrinterId),
                labelPrinterName = s("labelPrinterName", d.labelPrinterName),
                labelPrinterLink = linkOf(m["labelPrinterLink"], m["labelPrinterId"].orEmpty()),
                labelLanguage = s("labelLanguage", d.labelLanguage),
                labelDpi = i("labelDpi", d.labelDpi),
                labelGap = m["labelGap"]?.toFloatOrNull() ?: d.labelGap,
                labelDarkness = i("labelDarkness", d.labelDarkness),
                labelOffX = m["labelOffX"]?.toFloatOrNull() ?: d.labelOffX,
                labelOffY = m["labelOffY"]?.toFloatOrNull() ?: d.labelOffY,
                themeMode = m["themeMode"]?.takeIf { it in setOf("SYSTEM", "LIGHT", "DARK") } ?: d.themeMode,
                posView = m["posView"]?.takeIf { it in setOf("GRID", "LIST") } ?: d.posView,
                touchMode = m["touchMode"]?.takeIf { it in setOf("AUTO", "ON", "OFF") } ?: d.touchMode,
                seasonDesigns = b("seasonDesigns", d.seasonDesigns),
                modDelivery = b("modDelivery", d.modDelivery),
                deliveryFee = l("deliveryFee", d.deliveryFee).coerceAtLeast(0),
                deliveryZones = m["deliveryZones"] ?: d.deliveryZones,
                deliveryFeeTaxable = b("deliveryFeeTaxable", d.deliveryFeeTaxable),
                modEnvases = b("modEnvases", ExtraModules.missingDefault(m["businessType"], ExtraModule.ENVASES, b("extraModsSet", false))),
                modPromos = b("modPromos", ExtraModules.missingDefault(m["businessType"], ExtraModule.PROMOS, b("extraModsSet", false))),
                modRecipes = b("modRecipes", ExtraModules.missingDefault(m["businessType"], ExtraModule.RECIPES, b("extraModsSet", false))),
                extraModsSet = b("extraModsSet", false),
                shopConfig = m["shopConfig"] ?: d.shopConfig,
                catalogConfig = m["catalogConfig"] ?: d.catalogConfig,
            )
        }
    }
}

/**
 * Tipos de negocio y los módulos que traen encendidos. [weighs]: vende productos por peso (colmado, supermercado,
 * ferretería, otro); en los demás la báscula no se ofrece en la app salvo que ya la usen (ver [scaleShown]).
 */
enum class BusinessType(val title: String, val detail: String, val taller: Boolean, val imei: Boolean, val variants: Boolean, val quotes: Boolean, val labels: Boolean, val spa: Boolean = false, val carwash: Boolean = false, val insurance: Boolean = false, val pharma: Boolean = insurance, val weighs: Boolean = false,
    /** Pedidos a domicilio (77): de entrada en el colmado y el supermercado. */
    val delivery: Boolean = false,
    /** Envases retornables, promociones y recetas: lo que traen encendido (ver [ExtraModules] y la tabla de la guía 1.1). */
    val envases: Boolean = false, val promos: Boolean = false, val recipes: Boolean = false,
    /** Puntos para clientes encendidos al crear el negocio (solo un negocio nuevo: ver [applyNew]). */
    val loyalty: Boolean = false) {
    PHONES("Celulares y accesorios", "Con taller de reparación", true, true, true, true, true),
    REPAIR("Taller de reparación", "Equipos, órdenes y garantía", true, true, false, true, true),
    COLMADO("Colmado o minimarket", "Venta rápida del día a día", false, false, false, false, true, weighs = true, delivery = true, envases = true, promos = true),
    SUPER("Supermercado", "Muchos productos y varias cajas", false, false, false, false, true, weighs = true, delivery = true, envases = true, promos = true, recipes = true, loyalty = true),
    HARDWARE("Ferretería", "Cotizaciones y unidades", false, false, true, true, true, weighs = true, promos = true),
    CLOTHES("Ropa y calzado", "Tallas y colores", false, false, true, false, true),
    PHARMACY("Farmacia", "Seguros (ARS), lotes y controlados", false, false, false, false, true, insurance = true),
    SPA("Centro de masajes o spa", "Sesiones, terapeutas y cabinas", false, false, false, false, false, spa = true),
    CARWASH("Lavadero de vehículos", "Turnos, bahías y reservas", false, false, false, false, false, carwash = true),
    OTHER("Otro", "Tú eliges los módulos", false, false, false, true, true, weighs = true);

    fun apply(s: AppSettings) = s.copy(businessType = name, modTaller = taller, modImei = imei, modVariants = variants, modQuotes = quotes, modLabels = labels, modSpa = spa, modCarwash = carwash, modInsurance = insurance, modPharma = pharma, modDelivery = delivery,
        modEnvases = envases, modPromos = promos, modRecipes = recipes, extraModsSet = true)

    /**
     * El tipo de un negocio NUEVO (la primera vez que se configura): lo de [apply] y, en el supermercado, los puntos para
     * clientes encendidos. A un negocio que ya trabaja nunca se le cambian los puntos (se usa [apply]).
     */
    fun applyNew(s: AppSettings): AppSettings = apply(s).let { t ->
        if (loyalty && t.loyalty.isBlank()) t.copy(loyalty = Loyalty.encode(Loyalty.Config(on = true))) else t
    }

    companion object {
        fun of(name: String) = entries.firstOrNull { it.name == name }

        /**
         * Si la app ofrece la báscula (Configuración → Báscula de esta caja y Etiquetas de báscula): en los negocios que
         * pesan, o sin tipo elegido; en los demás (farmacia, celulares, ropa, masajes, lavadero), solo si ya la usan:
         * tienen productos por peso o una báscula configurada. Lo que se usa nunca se esconde.
         */
        fun scaleShown(s: AppSettings, weighedProducts: Boolean): Boolean =
            (of(s.businessType)?.weighs ?: true) || weighedProducts || s.liveScaleOn || s.scaleOn || s.scaleIp.isNotBlank()
    }
}

/**
 * Lista de terapeutas del centro de masajes guardada en la configuración: "Ana:30;Carlos:25", y con horario y
 * almuerzo "Ana:30:09.00-17.00:13.00" (las horas con punto para no chocar con los dos puntos).
 */
object Therapists {
    fun parse(s: String): List<Therapist> = s.split(';').mapNotNull { e ->
        val parts = e.split(':')
        val name = parts[0].trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val hours = parts.getOrNull(2)?.split('-')
        Therapist(
            name, parts.getOrNull(1)?.trim()?.toIntOrNull()?.coerceIn(0, 100) ?: 0,
            start = hours?.getOrNull(0)?.let(Clock::parse), end = hours?.getOrNull(1)?.let(Clock::parse),
            lunch = parts.getOrNull(3)?.let(Clock::parse),
        )
    }
    fun format(list: List<Therapist>) = list.filter { it.name.isNotBlank() }.joinToString(";") { t ->
        val base = "${t.name.replace(";", ",").replace(":", " ").trim()}:${t.pct}"
        val hours = if (t.start != null && t.end != null) ":${Clock.format(t.start, '.')}-${Clock.format(t.end, '.')}" else if (t.lunch != null) ":" else ""
        base + hours + (t.lunch?.let { ":${Clock.format(it, '.')}" } ?: "")
    }
}

/** Horas del día en minutos (9:30 = 570): "09:30", "9.30", "9", "2:30 pm". */
object Clock {
    fun parse(text: String): Int? {
        val t = text.trim().lowercase().replace(" ", "")
        if (t.isEmpty()) return null
        val pm = t.endsWith("pm"); val am = t.endsWith("am")
        val parts = t.removeSuffix("pm").removeSuffix("am").split(':', '.')
        var h = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
        if (h !in 0..24 || m !in 0..59) return null
        if (pm && h < 12) h += 12
        if (am && h == 12) h = 0
        return (h * 60 + m).coerceAtMost(24 * 60)
    }
    fun format(min: Int, sep: Char = ':') = "${(min / 60).toString().padStart(2, '0')}$sep${(min % 60).toString().padStart(2, '0')}"
    /** 13:30 → "1:30 pm". */
    fun label(min: Int): String {
        val h = min / 60; val m = min % 60
        val h12 = if (h % 12 == 0) 12 else h % 12
        return "$h12${if (m > 0) ":" + m.toString().padStart(2, '0') else ""} ${if (h < 12 || h == 24) "am" else "pm"}"
    }
}
