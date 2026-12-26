# Vitrina POS

Punto de venta con catálogo por fotos para **Android**, que también se puede instalar en **Windows**. Está hecho en Kotlin con Compose Multiplatform: el mismo código sirve para las dos plataformas.

Todo se guarda en el propio equipo, en un archivo local. No usa servidor, no necesita internet y no tiene cuentas en la nube.

<p>
  <img src="docs/capturas/01-inicio.jpg" width="200" alt="Inicio">
  <img src="docs/capturas/02-vender.jpg" width="200" alt="Vender">
  <img src="docs/capturas/03-cobro.jpg" width="200" alt="Cobro">
  <img src="docs/capturas/05-nuevo-producto.jpg" width="200" alt="Producto">
</p>

## Qué incluye

| Módulo | Qué hace |
|---|---|
| **Inicio** | Ventas y ganancia del día, comparación con ayer, estado de la caja, accesos rápidos, productos con stock bajo y últimas ventas. |
| **Vender (POS)** | Cuadrícula de fotos con precio y stock. Se toca un producto para agregarlo. Búsqueda por nombre o código, filtros por categoría y escáner de códigos con la cámara (en Windows, lector USB). |
| **Cobro** | Cantidades, precio por línea, descuento por monto o %, cliente, efectivo, tarjeta o transferencia, cambio automático y botones de monto rápido. |
| **Catálogo e inventario** | Lista o cuadrícula, filtros de stock bajo, agotados y sin foto, valor del inventario, categorías con color, entradas de mercancía, ajustes de stock y movimientos. |
| **Producto** | Foto con la cámara o la galería (comprimida a unos 150 KB), código de barras escaneado o generado, costo, precio, ganancia calculada, stock mínimo, unidad e impuesto. |
| **Clientes** | Ficha, historial de compras y cotizaciones de cada cliente, y botones para venderle o cotizarle. |
| **Proveedores** | Contacto, productos que surte y entrada de mercancía, que suma stock y actualiza el costo. |
| **Cotizaciones** | Numeración COT-0001, estados, PDF A4 con logo y fotos ([ejemplo](docs/capturas/cotizacion-A4.pdf)). Se comparte por WhatsApp o correo y se convierte en venta con un toque. |
| **Ventas** | Historial por día, detalle con vista previa del ticket, reimpresión, compartir como texto y anulación (devuelve el stock). |
| **Reportes** | Vendido, ganancia, ticket promedio, ventas por día, por forma de pago, más vendidos y valor del inventario. |
| **Caja** | Apertura con monto inicial y cierre con efectivo contado: muestra si cuadra, sobra o falta. |
| **Configuración** | Datos del negocio y logo, moneda, impuesto (incluido o sumado), impresora, cotizaciones, trabajo en red, usuarios y respaldo. |

### Etiquetas con QR

- Cada producto lleva un código. Si no se escribe, la app asigna uno de 13 dígitos que empieza en 200 (rango interno de tiendas).
- El QR guarda ese código: al escanearlo en Vender, el producto se agrega a la venta.
- 4 plantillas: **Precio + QR**, **Código de barras** (EAN-13 o Code 128), **Mini** y **Exhibición** (con el nombre de la tienda).
- Cualquier tamaño entre **20 × 10 mm y 80 × 60 mm**, con 50 × 30 y 40 × 30 listos. Si el código de barras no cabe legible, la plantilla usa QR.
- Al crear un producto, la app pregunta si imprimir sus etiquetas (una por unidad en stock).
- Salidas: PDF del tamaño exacto de la etiqueta (para el driver de la etiquetadora) u hojas adhesivas A4 o Carta (24, 21 o 65 por hoja A4, 30 por hoja Carta), con opción de empezar en cualquier etiqueta de una hoja usada.
- Probado: todas las plantillas caben en todos los tamaños y el QR y las barras se leen al imprimir a 203 dpi.
- **Impresión directa en la etiquetadora** (Configuración → Etiquetadora):
  - Conexión: Bluetooth (Android), impresora instalada en Windows (USB) o impresora de red por IP (puerto 9100, en los dos).
  - Lenguajes: **TSPL** (Xprinter, HPRT, Gprinter, Munbyn, TSC, iDPRT…), **ZPL** (Zebra y compatibles) y **ESC/POS** (impresoras de tickets con rollo de etiquetas).
  - Resolución 203 o 300 dpi, espacio entre etiquetas, oscuridad, ajuste de posición y etiqueta de prueba.
  - Cada producto se envía una vez y la impresora repite las copias.
  - Probado de punta a punta: lo que recibe una impresora de red simulada se vuelve a convertir en imagen y su QR se lee (TSPL, ZPL y ESC/POS; 203 y 300 dpi), también desde el APK en Android.
- Las etiquetadoras que solo funcionan con su propia app (Niimbot, Phomemo) no son compatibles.

### Taller de reparación

- Pestaña **Taller** en la barra de abajo (Clientes pasó a **Más**): números arriba (en el taller, listos por cobrar, esperando pieza, sin retirar +7 días, cobrado este mes), filtros por estado con su cuenta (salen de los estados del negocio), técnico, búsqueda por nombre, teléfono, IMEI o número REP, y en la computadora **lista o tablero** (arrastrar una tarjeta a otra columna cambia el estado).
- **Fotos** en cualquier momento (también entregada) y **visor** a pantalla completa: acercar, mover, pasar de foto, compartir, guardar y quitar.
- **Diagnóstico del técnico** (solo lo ve el taller: nunca sale en recibos, ventas, la página del cliente ni el WhatsApp) y **presupuesto aprobado** (WhatsApp, en persona o llamada).
- Al marcar **Listo**, pregunta si se le avisa al cliente por WhatsApp con el saldo correcto.
- **Recibir equipo** en 3 pasos: cliente y equipo (tipo, marca, modelo, IMEI/serie con escáner, color, PIN/patrón/contraseña que nunca se imprime), cómo llega (lista de revisión, accesorios, fotos) y confirmación (presupuesto, diagnóstico, abono, fecha de entrega, técnico, garantía).
- El abono se registra como un cobro normal: aparece en Caja, Ventas y Reportes.
- Al recibir se imprime la **etiqueta del equipo** (QR con el número REP, dueño, contacto, equipo, IMEI) en la etiquetadora, o se crea un PDF si no hay una; y el **comprobante** para el cliente en la impresora de tickets, con QR.
- Escanear la etiqueta (desde Taller, Vender o el escáner continuo) o escribir REP-0001 abre la orden.
- Cada cambio de estado queda en el historial con fecha y usuario.
- **Entregar y cobrar**: mano de obra (o el diagnóstico si no se reparó), repuestos del inventario que se descuentan del stock, y el abono ya pagado se resta. Se cobra el saldo en efectivo, tarjeta o transferencia y se imprime el comprobante de entrega con la garantía.
- **Garantía y reingresos**: la ficha del equipo entregado dice hasta qué fecha está vigente; con "↻ Reingresar este equipo" vuelve a entrar por garantía (sin costo), para otro arreglo o solo para revisión, con sus datos ya puestos y el historial del equipo (por los reingresos y el IMEI).
- **WhatsApp**: botón en la ficha con mensajes listos (recibido, presupuesto, esperando repuesto, listo, no reparado, recordatorio, gracias), que se pueden cambiar antes de enviar. Queda anotado en el historial.
- **Abandonados**: los equipos listos que pasan de los días configurados (90) se marcan en rojo y salen avisados en la lista del taller.
- **Estados editables** (Configuración → Taller → Estados del taller): renombrar, ordenar, agregar y quitar. Recibido, Listo, Entregado y No reparado son fijos (solo se renombran). No se puede quitar un estado que tenga órdenes.
- En Configuración → Taller: costo de diagnóstico, días de garantía, días para considerar un equipo abandonado y condiciones del comprobante.

### Facturación electrónica (e-CF de la DGII)

Más → Facturación electrónica. Para personas físicas y empresas (SRL, SA).
- **Datos del negocio**: tipo de contribuyente, RNC o cédula (con dígito verificador), razón social y dirección.
- **Certificado digital**: guía para comprarlo (Avansi/Viafirma, Digifirma) y abrir la página de la entidad; se agrega el .p12 con su contraseña, la app lo verifica con una firma de prueba y lo guarda cifrado (Keystore de Android / llave propia en Windows). El principal puede compartirlo cifrado con las cajas.
- **Trámite con la DGII**: lista de pasos con enlace a la Oficina Virtual (se hacen en la página de la DGII; no hay servicio para hacerlos desde otra app).
- **Secuencias e-NCF**: se registran los rangos autorizados; cada equipo toma bloques para poder facturar sin conexión.
- **Ambientes**: Pruebas, Certificación y Producción. Botón para probar la conexión (semilla firmada → token).
- **Al cobrar**: Consumo E32, Crédito fiscal E31 (pide RNC) o Gubernamental E45. Se arma el XML según el formato oficial, se firma (XMLDSig, C14N, RSA-SHA256) y se imprime con el QR, el código de seguridad y la fecha de firma.
- **Envío**: el equipo principal envía en segundo plano (resumen RFCE para consumos menores de RD$250,000; e-CF completo con consulta del TrackId para los demás). Sin internet, las facturas firmadas esperan con el plazo de 72 h a la vista.
- **Anular** una venta facturada emite una nota de crédito E34. Los abonos del taller se facturan aparte y la entrega factura el saldo, sin líneas negativas.
- Con la facturación activa no se restauran respaldos ni se cargan datos de ejemplo (se repetirían números).
- Pruebas: los XML de E31, E32, E33, E34, E45, RFCE y ANECF se validan contra los XSD oficiales (`desktopTest/resources/dgii-xsd`) y las firmas con el validador XMLDSig del JDK.
- Pendiente: servicios de recepción y aprobación comercial en internet (los exige la DGII para la certificación) y el asistente del set de pruebas.

### Escáner continuo

- En Vender y en Etiquetas, el botón de escanear abre la cámara y cada código que pasa se agrega solo, con pitido y vibración. El mismo código se cuenta una vez cada 1,5 s.
- Si un código no existe, ofrece crear el producto con ese código.
- Linterna para lugares oscuros. En Windows se usa un lector USB.

### Trabajo en red (varios equipos)

Varios celulares, tablets y computadoras trabajan con los mismos datos por Wi-Fi o cable de red, sin internet.

- Un equipo es el **principal** (lo ideal es la PC de la caja): guarda la base de datos, las fotos y los respaldos.
- Los demás se **conectan** escaneando el QR del principal o escribiendo su código de 6 números. La app busca sola los principales de la red.
- Lo que se hace en un equipo aparece en los demás en uno o dos segundos.
- Si un equipo conectado pierde la red, **sigue vendiendo**: las ventas quedan como pendientes (P1, P2…) y se envían solas al volver la conexión. El principal les asigna el número final.
- Desde el principal se ve qué equipos están conectados y se les puede quitar el acceso.
- Todo lo que viaja por la red va cifrado (AES-256-GCM) con una llave propia de cada equipo.
- Cada equipo usa su propia impresora y su propia caja.
- En Windows, la primera vez aparece el aviso del Firewall: hay que elegir "Permitir acceso" en redes privadas. Usa el puerto TCP 8740 y UDP 8741.

### Vender y cobrar en caja (opcional)

- Configuración → **Cobrar en caja**: el vendedor arma el pedido en su celular y lo envía a la caja; el cliente paga diciendo su número y su nombre (P-0157, Juan Méndez). "¿A nombre de quién?" sale solo con el nombre del cliente; con consumidor final el vendedor lo escribe. La TV lo muestra corto por privacidad (Juan M.).
- Lo que hace cada equipo (vende, cobra, entrega), apartar la mercancía, cuándo vence el pedido, si la caja cambia precios (sí, con PIN o no), despacho y llamado en la TV (solo con la cuenta en la nube).
- Cada equipo se anota solo en la lista la primera vez que se abre con el modo encendido (computadora: vende y cobra; celular: vende), con cualquier usuario; cambiar su papel pide el permiso de Configuración.
- Si se anula la venta de un pedido, el pedido queda "Anulado (se anuló su venta)" con la fecha y quién, y sale de "Por entregar" (una devolución no lo cambia).
- Red del local: si el equipo principal tiene una versión que no entiende los pedidos, el equipo avisa que hay que actualizarlo y guarda el pedido con su QR hasta entonces.
- La caja ve los pedidos en vivo (nube o red del local), los busca escaneando el papelito, por su número o por el nombre y los cobra con el cobro de siempre. La venta queda a nombre del vendedor (comisión) y de quien cobró.
- Sin internet: el pedido lleva un número del equipo (P-K7-03) y un QR con todo el pedido; la caja lo crea al escanearlo y se junta solo al volver la conexión (formato en `core/.../data/Orders.kt`).
- Guía: sección 2.10.

### Áreas del negocio (opcional)

- Configuración → **Áreas del negocio**: un solo local, una sola cuenta y un solo RNC dividido en partes (colmado y ferretería), cada una con su color e ícono, sus productos, cajas, cierres, ganancias y reportes.
- El producto tiene su área (o la de su categoría; "Productos sin área van a" para lo demás). Cada línea de la venta guarda el área del producto al vender: una venta puede llevar de las dos áreas y cada producto cuenta en la suya.
- Cada equipo usa un área o todas (la caja de un área ve solo sus productos y hace los cierres de esa área). "Cada caja vende solo su área" y "Cada empleado ve solo su área" son opcionales; el administrador ve todo.
- El ticket lleva el área debajo del nombre del negocio y, al pie, la caja y quién atendió. Inicio, Reportes, Inventario, Cuentas por pagar, los cierres de Caja y la Pantalla para clientes tienen el selector "Todo el negocio · Colmado · Ferretería".
- Las existencias y la facturación electrónica no cambian (mismo local, mismo RNC y la misma numeración). Funciona sin internet y con equipos viejos (sus ventas toman el área del producto al llegar). Guía: sección 1.8.

### Usuarios con PIN

Cada persona entra con su nombre y PIN, y queda registrado quién vendió, quién anuló y quién ajustó stock.

| Rol | Puede |
|---|---|
| Administrador | Todo: configuración, usuarios, trabajo en red, anular ventas, reportes y ganancias. |
| Vendedor | Vender, cotizar, clientes y catálogo. No anula ventas, no borra registros ni ve ganancias. |
| Técnico | Como vendedor, y además las órdenes del taller (próxima fase). |

### Impresión de tickets

- Papel de **58 mm** (32 caracteres) u **80 mm** (48 caracteres). Se elige en Configuración.
- Comandos **ESC/POS**, compatibles con la mayoría de impresoras térmicas.
- **Android:** por Bluetooth. Primero hay que vincular la impresora en los ajustes de Bluetooth del teléfono.
- **Windows:** con cualquier impresora instalada en el sistema.
- Acentos y ñ con la tabla PC850. Si una impresora muestra símbolos raros, se activa "Imprimir sin acentos".
- Opcional: abrir la gaveta de dinero e imprimir automáticamente al cobrar.

### Respaldo

"Crear respaldo" genera un `.zip` con la base de datos y las fotos. Se puede guardar en el teléfono, en una USB o en Drive, y restaurarlo en otro teléfono o en la PC con Windows.

## Cómo compilar

Requisitos: JDK 17 o superior, y Android SDK para el APK.

```bash
cd vitrina-pos

# APK de Android (sale en composeApp/build/outputs/apk/release/)
./gradlew :composeApp:assembleRelease

# APK de Vitrina Pedidos, la app de los clientes (sale en pedidosApp/build/outputs/apk/release/)
./gradlew :pedidosApp:assembleRelease

# Abrir la versión de escritorio
./gradlew :composeApp:run

# Instalador de Windows (.msi); hay que ejecutarlo en Windows
./gradlew :composeApp:packageMsi

# Pruebas (dinero, impuestos, ventas, stock, PDF, respaldo y trabajo en red con dos equipos)
./gradlew :composeApp:desktopTest

# Capturas de pantalla con datos de ejemplo
./gradlew :composeApp:desktopTest -Dscreenshots=/ruta/carpeta
```

El flujo `.github/workflows/vitrina-pos.yml` compila el APK y el instalador de Windows en GitHub Actions y los deja como artefactos descargables.

> El APK de `release` está firmado con la clave de depuración para poder instalarlo y probarlo. Antes de distribuirlo hay que configurar una firma propia en `composeApp/build.gradle.kts`.

## Estructura

```
composeApp/src/
  commonMain/            Código compartido (Android y Windows)
    sqldelight/          Tablas y consultas de la base de datos local
    kotlin/.../data      Repositorio, dinero e impuestos, fechas, respaldo, datos de ejemplo
    kotlin/.../net       Trabajo en red: servidor del principal, cliente, cifrado y búsqueda de equipos
    kotlin/.../print     Ticket ESC/POS para 58 y 80 mm
    kotlin/.../pdf       Cotización A4
    kotlin/.../ui        Tema, componentes y pantallas
  androidMain/           Cámara, galería, escáner, Bluetooth, PDF y compartir en Android
  desktopMain/           Archivos, impresoras de Windows y PDF (PDFBox) en escritorio
  desktopTest/           Pruebas y generador de capturas
```

Todo el dinero se guarda en centavos (números enteros) para evitar errores de redondeo. Las fotos se guardan solo por nombre de archivo para que los respaldos funcionen en cualquier equipo.
