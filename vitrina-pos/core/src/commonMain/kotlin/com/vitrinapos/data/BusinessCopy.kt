package com.vitrinapos.data

/**
 * Los textos de ejemplo según el tipo de negocio, en un solo lugar: la muestra del ticket, los productos de ejemplo, lo que se
 * escribe de ejemplo en los campos (detalle del servicio, motivo de la deuda, puesto…) y las frases que nombran a otros
 * negocios. Así un centro de masajes no ve "Funda Samsung", "liberaciones" ni "lavadores" (ver [BusinessFeatures]).
 * "Otro": textos que sirven para cualquier negocio. Sin tipo elegido (las instalaciones de antes, que eran tiendas de celulares
 * con todo encendido) quedan los de siempre, los de celulares.
 */
object BusinessCopy {
    private fun t(s: AppSettings): BusinessType = BusinessType.of(s.businessType) ?: BusinessType.PHONES

    /** Una línea de la muestra del ticket: nombre, cantidad, precio (centavos) y precio de lista (0 = sin rebaja). */
    data class Line(val name: String, val qty: Double, val price: Long, val list: Long = 0)

    /** La muestra del ticket (Configuración → Impresora y ticket, la galería de diseños e "Imprimir esta muestra"). */
    fun ticketLines(s: AppSettings): List<Line> = when (t(s)) {
        BusinessType.PHONES -> listOf(Line("Copia a Color", 1.0, 1_500), Line("Funda Samsung A15", 1.0, 35_000, 40_000), Line("Cargador tipo C", 2.0, 27_500))
        BusinessType.REPAIR -> listOf(Line("Cambio de pantalla", 1.0, 350_000, 400_000), Line("Mica cristal", 1.0, 25_000), Line("Limpieza de puerto", 1.0, 30_000))
        BusinessType.COLMADO -> listOf(Line("Arroz 1 lb", 3.0, 3_500), Line("Refresco 2 L", 1.0, 12_500, 14_000), Line("Huevos (unidad)", 6.0, 1_000))
        BusinessType.SUPER -> listOf(Line("Arroz 5 lb", 1.0, 22_500), Line("Leche 1 L", 2.0, 8_500, 9_500), Line("Detergente 1 kg", 1.0, 19_500))
        BusinessType.HARDWARE -> listOf(Line("Tubo PVC 1/2\"", 2.0, 18_500), Line("Cinta aislante", 1.0, 7_500, 9_000), Line("Tornillos (funda)", 1.0, 12_000))
        BusinessType.CLOTHES -> listOf(Line("Camiseta básica M", 2.0, 45_000), Line("Jeans 32", 1.0, 120_000, 150_000), Line("Medias (par)", 1.0, 15_000))
        BusinessType.PHARMACY -> listOf(Line("Acetaminofén 500 mg", 1.0, 9_500), Line("Suero oral", 2.0, 6_500, 7_500), Line("Alcohol 16 oz", 1.0, 12_000))
        BusinessType.SPA -> listOf(Line("Masaje relajante 60 min", 1.0, 250_000, 280_000), Line("Aceite de lavanda", 1.0, 45_000))
        BusinessType.CARWASH -> listOf(Line("Lavado completo", 1.0, 50_000, 60_000), Line("Ambientador", 1.0, 15_000))
        BusinessType.OTHER -> listOf(Line("Producto de ejemplo", 2.0, 15_000), Line("Servicio de ejemplo", 1.0, 50_000, 60_000))
    }

    /** "Precio y costo al vender" en la ficha de un servicio: lo que se escribe de ejemplo en "Pedir un detalle". */
    fun askDetailPlaceholder(s: AppSettings, imeiShown: Boolean): String = when (t(s)) {
        BusinessType.PHONES, BusinessType.REPAIR -> if (imeiShown) "Ej.: Modelo / IMEI" else "Ej.: Modelo"
        BusinessType.SPA -> "Ej.: zona, duración"
        BusinessType.CARWASH -> "Ej.: tamaño, placa"
        else -> "Ej.: detalle"
    }

    /** "Precio y costo al vender": para qué sirve (el recuadro verde). */
    fun askPriceHint(s: AppSettings): String = when (t(s)) {
        BusinessType.PHONES, BusinessType.REPAIR -> "Ideal para liberaciones, servicios de páginas o trabajos que cambian según el modelo."
        BusinessType.SPA -> "Ideal para tratamientos que cambian según la zona o el tiempo."
        BusinessType.CARWASH -> "Ideal para trabajos que cambian según el vehículo."
        else -> "Ideal para trabajos que cambian cada vez."
    }

    /** Motivo de una deuda (Cuentas por cobrar → Nueva deuda). */
    fun debtReasonPlaceholder(s: AppSettings): String = when (t(s)) {
        BusinessType.PHONES, BusinessType.REPAIR -> "Ej.: le arreglé la pantalla y quedó en pagar"
        BusinessType.SPA -> "Ej.: se hizo un masaje y quedó en pagar"
        BusinessType.CARWASH -> "Ej.: lavó la yipeta y quedó en pagar"
        else -> "Ej.: se llevó mercancía y quedó en pagar"
    }

    /** El puesto de un empleado (lo que se escribe de ejemplo). */
    fun jobPlaceholder(s: AppSettings): String = when (t(s)) {
        BusinessType.SPA -> "Recepcionista, terapeuta…"
        BusinessType.CARWASH -> "Cajera, lavador…"
        BusinessType.PHONES, BusinessType.REPAIR -> "Vendedor, técnico…"
        BusinessType.COLMADO, BusinessType.SUPER -> "Cajera, delivery…"
        BusinessType.PHARMACY -> "Cajera, farmacéutico…"
        else -> "Cajera, vendedor…"
    }

    /** El ponchador: quién más lo usa ("Sirve también para quien no usa la app (…)"). */
    fun punchHelpers(s: AppSettings): String = when (t(s)) {
        BusinessType.CARWASH -> "lavadores, ayudantes"
        BusinessType.SPA -> "terapeutas, ayudantes"
        else -> "ayudantes, mensajeros"
    }

    /** Las áreas del negocio: el ejemplo ("Un solo RNC dividido en partes: …"). */
    fun areasExample(s: AppSettings): String = when (t(s)) {
        BusinessType.COLMADO -> "colmado y bebidas…"
        BusinessType.SUPER -> "súper, carnicería…"
        BusinessType.HARDWARE -> "ferretería y pinturas…"
        else -> "colmado, ferretería…"
    }

    /** Tarjetas de regalo: el ejemplo de "Un servicio". */
    fun giftServiceExample(s: AppSettings): String = when (t(s)) {
        BusinessType.SPA -> "Masaje, facial…"
        BusinessType.CARWASH -> "Lavado completo…"
        BusinessType.PHONES, BusinessType.REPAIR -> "Cambio de pantalla…"
        else -> "Un servicio de tu catálogo"
    }

    /** Un producto o servicio de ejemplo ("Cargar productos de ejemplo" en Datos y respaldo). */
    data class SampleProduct(val name: String, val code: String, val cat: String, val cost: Long, val price: Long, val stock: Double, val min: Double,
                             val supplier: Int = 0, val service: Boolean = false, val sessions: Int = 0)

    /** Un cliente de ejemplo: nombre, teléfono, RNC y dirección. */
    data class SampleClient(val name: String, val phone: String, val taxId: String = "", val address: String = "")

    /** Los datos de ejemplo de un tipo de negocio: categorías, proveedores (nombre, contacto, teléfono), productos y clientes. */
    data class Samples(val categories: List<String>, val suppliers: List<Triple<String, String, String>>, val products: List<SampleProduct>, val clients: List<SampleClient>)

    private val people = listOf(SampleClient("María Rodríguez", "809-555-0142"), SampleClient("José Peña", "829-555-0187"))

    /** Los productos de ejemplo que le tocan a su tipo de negocio (un spa recibe servicios y paquetes de masajes). */
    fun samples(s: AppSettings): Samples = when (t(s)) {
        BusinessType.PHONES, BusinessType.REPAIR -> Samples(
            listOf("Cargadores", "Audio", "Fundas", "Micas", "Energía", "Cables"),
            listOf(Triple("TecnoImport", "Pedro Almonte", "809-555-0177"), Triple("Distribuidora Caribe", "Laura Pérez", "809-555-0133")),
            listOf(
                SampleProduct("Cargador USB-C 20 W", "CRG-020", "Cargadores", 45000, 85000, 2.0, 3.0, 0),
                SampleProduct("Cargador de carro doble USB", "CRG-110", "Cargadores", 30000, 60000, 9.0, 3.0, 0),
                SampleProduct("Audífonos Bluetooth Pro", "AUD-210", "Audio", 70000, 120000, 8.0, 3.0, 0),
                SampleProduct("Bocina portátil mini", "AUD-305", "Audio", 60000, 110000, 5.0, 2.0, 1),
                SampleProduct("Funda silicona A54", "FND-054", "Fundas", 12000, 30000, 12.0, 4.0, 1),
                SampleProduct("Funda antigolpe iPhone 13", "FND-113", "Fundas", 15000, 35000, 7.0, 4.0, 1),
                SampleProduct("Mica cristal iPhone 13", "MIC-113", "Micas", 8000, 25000, 0.0, 5.0, 1),
                SampleProduct("Mica cristal A54", "MIC-054", "Micas", 8000, 25000, 20.0, 5.0, 1),
                SampleProduct("Power bank 10 000 mAh", "PWB-100", "Energía", 90000, 145000, 3.0, 3.0, 0),
                SampleProduct("Cable Lightning 1 m", "CBL-001", "Cables", 12000, 30000, 15.0, 5.0, 0),
                SampleProduct("Cable USB-C a USB-C 1 m", "CBL-002", "Cables", 12000, 30000, 18.0, 5.0, 0),
            ),
            people + SampleClient("Taller Centro SRL", "809-555-0123", "131000000", "Av. Principal #10"),
        )
        BusinessType.SPA -> Samples(
            listOf("Masajes", "Faciales", "Paquetes", "Productos"),
            listOf(Triple("Aromas del Caribe", "Laura Pérez", "809-555-0133")),
            listOf(
                SampleProduct("Masaje relajante 60 min", "MAS-060", "Masajes", 0, 250000, 0.0, 0.0, service = true),
                SampleProduct("Masaje descontracturante 60 min", "MAS-061", "Masajes", 0, 300000, 0.0, 0.0, service = true),
                SampleProduct("Masaje con piedras calientes", "MAS-090", "Masajes", 0, 350000, 0.0, 0.0, service = true),
                SampleProduct("Facial hidratante", "FAC-001", "Faciales", 0, 200000, 0.0, 0.0, service = true),
                SampleProduct("Paquete 5 masajes relajantes", "PAQ-005", "Paquetes", 0, 1100000, 0.0, 0.0, service = true, sessions = 5),
                SampleProduct("Paquete 10 masajes relajantes", "PAQ-010", "Paquetes", 0, 2000000, 0.0, 0.0, service = true, sessions = 10),
                SampleProduct("Aceite de lavanda", "ACE-001", "Productos", 20000, 45000, 10.0, 3.0),
                SampleProduct("Crema corporal", "CRE-001", "Productos", 25000, 55000, 8.0, 3.0),
            ),
            people,
        )
        BusinessType.CARWASH -> Samples(
            listOf("Lavados", "Detallado", "Productos"),
            listOf(Triple("Químicos del Este", "Pedro Almonte", "809-555-0177")),
            listOf(
                SampleProduct("Lavado sencillo", "LAV-001", "Lavados", 0, 30000, 0.0, 0.0, service = true),
                SampleProduct("Lavado completo", "LAV-002", "Lavados", 0, 50000, 0.0, 0.0, service = true),
                SampleProduct("Lavado de motor", "LAV-003", "Lavados", 0, 60000, 0.0, 0.0, service = true),
                SampleProduct("Brillado y encerado", "DET-001", "Detallado", 0, 150000, 0.0, 0.0, service = true),
                SampleProduct("Ambientador", "PRO-001", "Productos", 6000, 15000, 20.0, 5.0),
                SampleProduct("Paño de microfibra", "PRO-002", "Productos", 8000, 20000, 12.0, 4.0),
            ),
            people,
        )
        BusinessType.COLMADO, BusinessType.SUPER -> Samples(
            listOf("Víveres", "Bebidas", "Limpieza", "Lácteos"),
            listOf(Triple("Distribuidora Caribe", "Laura Pérez", "809-555-0133"), Triple("Almacén del Norte", "Pedro Almonte", "809-555-0177")),
            listOf(
                SampleProduct("Arroz selecto 1 lb", "VIV-001", "Víveres", 2800, 3500, 50.0, 10.0, 1),
                SampleProduct("Habichuelas rojas 1 lb", "VIV-002", "Víveres", 5500, 7000, 30.0, 10.0, 1),
                SampleProduct("Aceite 32 oz", "VIV-003", "Víveres", 16000, 20000, 12.0, 4.0, 1),
                SampleProduct("Refresco 2 L", "BEB-001", "Bebidas", 10000, 12500, 24.0, 6.0, 0),
                SampleProduct("Agua 20 oz", "BEB-002", "Bebidas", 1500, 2500, 48.0, 12.0, 0),
                SampleProduct("Detergente 500 g", "LIM-001", "Limpieza", 7500, 9500, 15.0, 5.0, 1),
                SampleProduct("Cloro 1 galón", "LIM-002", "Limpieza", 9000, 12000, 10.0, 3.0, 1),
                SampleProduct("Leche 1 L", "LAC-001", "Lácteos", 7000, 8500, 20.0, 6.0, 0),
            ),
            people,
        )
        BusinessType.HARDWARE -> Samples(
            listOf("Plomería", "Electricidad", "Pinturas", "Herramientas"),
            listOf(Triple("Ferretera Nacional", "Pedro Almonte", "809-555-0177")),
            listOf(
                SampleProduct("Tubo PVC 1/2\"", "PLO-001", "Plomería", 12000, 18500, 40.0, 10.0),
                SampleProduct("Codo PVC 1/2\"", "PLO-002", "Plomería", 1500, 3000, 100.0, 20.0),
                SampleProduct("Cinta aislante", "ELE-001", "Electricidad", 4500, 7500, 30.0, 10.0),
                SampleProduct("Bombillo LED 9 W", "ELE-002", "Electricidad", 6000, 11000, 25.0, 8.0),
                SampleProduct("Pintura blanca galón", "PIN-001", "Pinturas", 65000, 95000, 10.0, 3.0),
                SampleProduct("Martillo", "HER-001", "Herramientas", 25000, 45000, 6.0, 2.0),
            ),
            people,
        )
        BusinessType.CLOTHES -> Samples(
            listOf("Caballeros", "Damas", "Calzado", "Accesorios"),
            listOf(Triple("Textiles del Cibao", "Laura Pérez", "809-555-0133")),
            listOf(
                SampleProduct("Camiseta básica", "CAB-001", "Caballeros", 20000, 45000, 20.0, 5.0),
                SampleProduct("Jeans clásico", "CAB-002", "Caballeros", 60000, 120000, 12.0, 4.0),
                SampleProduct("Blusa de algodón", "DAM-001", "Damas", 25000, 55000, 15.0, 4.0),
                SampleProduct("Tenis deportivos", "CAL-001", "Calzado", 90000, 180000, 8.0, 2.0),
                SampleProduct("Correa de piel", "ACC-001", "Accesorios", 15000, 35000, 10.0, 3.0),
            ),
            people,
        )
        BusinessType.PHARMACY -> Samples(
            listOf("Analgésicos", "Vitaminas", "Cuidado personal"),
            listOf(Triple("Distribuidora Médica", "Laura Pérez", "809-555-0133")),
            listOf(
                SampleProduct("Acetaminofén 500 mg", "ANA-001", "Analgésicos", 6000, 9500, 30.0, 10.0),
                SampleProduct("Ibuprofeno 400 mg", "ANA-002", "Analgésicos", 7000, 11000, 25.0, 10.0),
                SampleProduct("Vitamina C 1000 mg", "VIT-001", "Vitaminas", 18000, 27500, 15.0, 5.0),
                SampleProduct("Suero oral", "CUI-001", "Cuidado personal", 4500, 6500, 20.0, 6.0),
                SampleProduct("Alcohol 16 oz", "CUI-002", "Cuidado personal", 8000, 12000, 18.0, 6.0),
            ),
            people,
        )
        BusinessType.OTHER -> Samples(
            listOf("Productos", "Servicios"),
            listOf(Triple("Distribuidora Caribe", "Laura Pérez", "809-555-0133")),
            listOf(
                SampleProduct("Producto de ejemplo A", "PRD-001", "Productos", 10000, 15000, 10.0, 3.0),
                SampleProduct("Producto de ejemplo B", "PRD-002", "Productos", 20000, 30000, 5.0, 2.0),
                SampleProduct("Servicio de ejemplo", "SRV-001", "Servicios", 0, 50000, 0.0, 0.0, service = true),
            ),
            people,
        )
    }
}
