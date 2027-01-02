# Vitrina POS 2.0 — la nube

Estado: **2.0a–2.0e, 2.1, 2.2a, 2.2b, 2.3 2.4a–2.4c, 2.5 y 2.6 hechas** (29/11/2026). 2.1: sesión con la cuenta del negocio (Iniciar sesión, varios negocios, Cambiar de usuario, Cerrar sesión de la cuenta). 2.2a: sucursales con inventario por sucursal (tablas branch y branchStock; product.stock es el total), equipo en una sucursal (lo decide el dueño en la nube), usuarios por sucursal y límite por plan. 2.2b: transferencias entre sucursales (tablas transfer y transferItem: sale al enviar, entra al recibir, "Llegó diferente", cancelar), reportes por sucursal y ticket con los datos de la sucursal. 2.3: empleados con su propio correo (tabla miembro, V3): el administrador invita, llega un código, el empleado lo activa con su contraseña; su celular queda solo para él y el administrador le quita el acceso cuando quiera. 2.0e: panel web en `/panel` del mismo servidor (clave ADMIN_TOKEN): resumen, negocios (plan, pagos, prueba, módulos extra, equipos, contraseña temporal, respaldo, suspender) y planes (precios, límites y módulos). 2.4a (v1.18.0–1.18.1): facturación electrónica en la nube: el certificado se sube una vez (cifrado con MASTER_KEY en la base del negocio; resumen en el ajuste `fiscalCloudCert`), la nube firma las ventas con internet y envía a la DGII con su propio trabajador (Tenants.onOpen → startFiscal); con "Firmar sin internet en los equipos" (`fiscalCertOnClients`) cada equipo trae su copia (`/v1/fiscal/certificado/copia`, anotada en `fiscalCertCopies`) y un bloque de números propio; sin copia, sin internet no se factura. "Pasar mis datos a la nube" ya admite negocios que facturan. 2.4b (v1.19.0): receptor electrónico en la nube, según "Descripción Técnica Emisores Electrónicos" (02-01-2026): `/dgii/<RNC>/fe/autenticacion/api/semilla|validacioncertificado`, `/fe/recepcion/api/ecf` (acuse de recibo ARECF firmado; motivos 1–4) y `/fe/aprobacioncomercial/api/ecf` (ACECF de los clientes); tabla `receptor` (V4) RNC→negocio, sin RNC repetido; tabla `ecfReceived` (versión 11 de la base) con Facturas recibidas, Aprobar/Rechazar (ACECF firmado, copia a la DGII y entrega al suplidor por el directorio de la DGII) y "Registrar como compra". 2.4c (v1.20.0): cuando la DGII acepta una e-CF con RNC (31, 33, 34, 44, 45), la nube busca al cliente en el directorio de la DGII y la entrega en su `/fe/recepcion/api/ecf` (con su autenticación si la publica); guarda el acuse (DELIVERED / NOT_RECEIVED / NOT_ELECTRONIC / ERROR tras 6 intentos; base versión 12, las anteriores quedan SKIPPED). Botón Reintentar (`/v1/fiscal/reentregar/{id}`). 2.5 (v1.21.0): temas. 2.6 (v1.22.0): impresos y comodidades. Servidor: `server/instalar.sh` (en el Droplet: `vitrina-actualizar`).

Propuesta visual: https://claude.ai/artifact/AfyLU9DEuaEVVWgQu6XZ9w

## Decisiones tomadas (26/11/2026)

| Tema | Decisión |
|---|---|
| Arquitectura | Una base de datos por negocio (el mismo motor y las mismas reglas de la app) + PostgreSQL administrado para cuentas, usuarios, equipos, sesiones y suscripciones. Servidor en un Droplet de DigitalOcean con volumen; fotos y respaldos nocturnos en Spaces. |
| Dirección | `api.facturaprord.online` para el servidor; `pos.facturaprord.online` para la versión de navegador (2.x). |
| Equipos | Cada equipo inicia sesión por su cuenta; desaparece el "equipo principal". Copia local y cola sin conexión en cada equipo. |
| Recuperar contraseña | Las dos vías: por correo (servicio de envío, por ejemplo Resend) **y** desde el panel administrativo del dueño de Vitrina. |
| Cobro | Por **plan con módulos** (ver abajo). |
| Factura Pro RD | Pendiente de revisar su repositorio para decidir si comparten cuentas. |

## Panel administrativo (dueño de Vitrina POS)

Página web privada solo para el dueño del servicio:

- Lista de negocios con su plan, estado (prueba, activo, vencido, suspendido), equipos y último uso.
- Restablecer la contraseña de una cuenta (genera un enlace o una contraseña temporal; queda en la actividad).
- Cambiar el plan, agregar o quitar módulos sueltos, extender la prueba, suspender o reactivar.
- Ver y revocar equipos de un negocio.
- Descargar el respaldo de un negocio.

## Planes con módulos

Cada negocio tiene **un plan** y, si quiere, **módulos extra** sueltos. El plan dice qué módulos están *disponibles*; el negocio decide cuáles *mostrar* (Configuración → Módulos, ya existe desde la 1.10). Así nadie queda sin acceso: un módulo que no está en su plan se puede agregar suelto.

### Módulos (claves en el sistema)

| Clave | Módulo |
|---|---|
| `ventas` | Vender, caja, catálogo, clientes, reportes (siempre incluido) |
| `inventario` | Compras con NCF, costo promedio, conteo, mermas, kardex, devoluciones |
| `taller` | Taller de reparación |
| `imei` | IMEI y número de serie |
| `variantes` | Variantes (color, capacidad, talla) |
| `cotizaciones` | Cotizaciones en PDF |
| `etiquetas` | Etiquetas con QR y precio |
| `facturacion` | Facturación electrónica (e-CF de la DGII) |
| `actividad` | Registro de actividad |
| `multiequipo` | Varios equipos y usuarios a la vez |

### Planes propuestos (precios por definir)

| | Esencial | Negocio | Pro |
|---|---|---|---|
| Equipos | 1 | 3 | 10 |
| Usuarios | 2 | 6 | ilimitados |
| ventas | ✓ | ✓ | ✓ |
| inventario | — | ✓ | ✓ |
| cotizaciones | — | ✓ | ✓ |
| etiquetas | ✓ | ✓ | ✓ |
| variantes | — | ✓ | ✓ |
| actividad | — | ✓ | ✓ |
| multiequipo | — | ✓ | ✓ |
| imei | — | — | ✓ |
| taller | extra | extra | ✓ |
| facturacion | extra | extra | ✓ |

Prueba gratis de 14 días con el plan Pro. Al vencer sin pago: 7 días de gracia; después la app queda en solo lectura (se puede consultar y respaldar, no vender), nunca se borran datos.

### Tablas (PostgreSQL)

- `plan(id, nombre, precio_mensual, precio_anual, max_equipos, max_usuarios, activo)`
- `plan_modulo(plan_id, modulo)`
- `cuenta(id, correo, hash_contrasena, nombre, creada)`
- `negocio(id, cuenta_id, nombre, tipo, base_archivo, creado)`
- `suscripcion(negocio_id, plan_id, estado, prueba_hasta, pagado_hasta, periodo)`
- `modulo_extra(negocio_id, modulo, precio_mensual, desde, hasta)`
- `equipo(id, negocio_id, nombre, plataforma, llave_hash, ultimo_uso, revocado)`
- `sesion(id, equipo_id, usuario, vence, renovada)`
- `restablecimiento(id, cuenta_id, token_hash, vence, usado, por_admin)`

El servidor calcula los módulos efectivos (plan + extras) y los envía a cada equipo al iniciar sesión; también los vuelve a revisar en cada operación.

## Etapas

1. **2.0a** Núcleo compartido (lógica separada de las pantallas).
2. **2.0b** Servidor: cuentas, equipos, sesiones, planes y módulos, permisos verificados, respaldos, Docker.
3. **2.0c** App: crear cuenta, iniciar sesión, autorizar equipo, panel de equipos, pasar datos a la nube.
4. **2.0d** Puesta en marcha en DigitalOcean y DNS; prueba con la tienda del dueño.
5. **2.0e** Panel administrativo web. ✔

## Hecho: Ventas a crédito (v1.26.0)

Cobro a crédito con límite por cliente, abono inicial y plazo; cuentas por cobrar; abonos con recibo (y anulación); caja, reportes, devoluciones y anulaciones; e-CF a crédito (TipoPago 2, FechaLimitePago, FormaPago 4). Permisos "Vender a crédito" y "Cobrar abonos".

## Hecho: Centro de masajes, fase A (v1.27.0)

Paquetes de sesiones (servicio con sesiones y vencimiento), venta con cliente obligatorio, ficha con notas de salud y paquetes, "Usar 1 sesión" con terapeuta y cabina, ticket con sesiones usadas y disponibles, anular sesión, protecciones al anular o devolver la venta. Módulo "spa" en todos los planes de la nube.

## Hecho: Centro de masajes, fase B (v1.28.0)

Agenda por terapeuta y cabina (lista en el celular, cuadrícula en la PC) sin cruces de horario; estados de la cita; terminar con paquete usa la sesión y abre su ticket, sin paquete se cobra en Vender; recordatorio por WhatsApp; terapeutas con % de comisión y resumen del mes; citas de hoy en Inicio.

## Hecho: Centro de masajes, fase C (v1.29.0)

Reportes del spa (sesiones, paquetes y regalos, citas, sesiones prepagadas por dar, vencen pronto y para renovar, con WhatsApp), recordatorios de las citas de mañana y paquetes de regalo con su tarjeta.

## Hecho: 2.7d · e-CF en la nube (v1.30.0)

El envío a la DGII es un servicio del servidor (despachador por cola con marca en disco): sigue aunque la base del negocio se cierre o el servidor reinicie; una base en uso no se cierra; un candado por negocio al abrir; equipo, plan y suscripción en memoria 30 s (toda escritura los borra). Arreglo: la migración V5 (módulo "spa" en los planes) no estaba registrada.

## Siguiente: 2.7e · Rapidez de la app

## Siguiente: 2.7 · Blindaje (revisión completa del 29/11/2026)

Hecho: 2.7a Datos a salvo (v1.23.0) y 2.7b e-CF firme: el envío (v1.24.0: un solo envío, verificar con la DGII antes de reenviar, consultas espaciadas y "Por revisar" a las 72 h, ventas "Por confirmar" y e-NCF sin uso). 2.7c e-CF firme: los casos (v1.25.0: volver a emitir un rechazado, anulación ANECF automática de números sin usar, ventas por peso con 2 decimales y avisos de certificado y secuencias).

Ver `docs/auditoria-2.7.md`: 25 puntos (4 críticos) y el plan 2.7a Datos a salvo → 2.7b Facturación electrónica firme → 2.7c Rendimiento y crecimiento → 2.7d Vigilancia. Después: 2.8 Cobro del servicio, 2.9 Asistente de certificación DGII, 3.x navegador y Factura Pro RD.

## Pendiente del dueño

- Precios de cada plan y de los módulos extra.
- Confirmar si el Taller va como módulo extra en Esencial y Negocio, o incluido en todos.
- Acceso al repositorio de Factura Pro RD.
- Cuenta de DigitalOcean (cuando se arranque 2.0d) y dónde está registrado el dominio.
- Para 2.7a: cuenta de DigitalOcean Spaces (copias fuera del servidor). Para 2.7d: correo para las alertas.

## Hecho: 2.5 · Temas (v1.21.0)

Paleta oscura en grises (Theme.kt), transición de 350 ms, íconos con su color (ui/theme/IconColors.kt, BarsIcon para Reportes), selector Sistema/Claro/Oscuro (ajuste local `themeMode`, ThemeSelector en la barra lateral y en Más), tema del sistema en vivo en Windows (registro, JNA) y Mac (`defaults`), barra de título oscura (DWM en Windows, NSAppearance en Mac) y barra de estado de Android según el tema.

Lo que se pidió:

- **Modo oscuro de verdad**: la tarjeta verde de Inicio (ventas de hoy, % contra ayer, número de ventas) pasa a gris oscuro con un leve toque de claridad. Igual toda tarjeta de color completo (por ejemplo, las de productos y servicios sin foto en Catálogo y Vender): tonos apagados en oscuro, no colores fuertes.
- **Íconos con su color natural** (en modo claro y oscuro): cotización = hoja gris/blanca, taller = llave de su color, reportes = barras de colores, etc. Que no sean todos verdes. Los textos verdes se quedan como están.
- **Cambio rápido de tema**: botón para pasar de oscuro a claro y al revés en un toque (en la computadora, a la vista; en el celular también, por la regla de paridad), con tres opciones guardadas: Sistema, Claro, Oscuro.
- **Seguir al sistema en vivo**: hoy la app lee el modo del sistema solo al abrir (`isSystemInDarkTheme` en Theme.kt); en "Sistema" debe cambiar al momento si Windows, Mac o Android cambian de modo, con una transición suave de colores.
- Antes de implementar: maquetas en claro y oscuro, celular y computadora.

## Hecho: 2.6 · Impresos y comodidades (v1.22.0)

Ticket con dos diseños a elegir (ajuste `ticketDesign`: CLASSIC "Ordenado" en columnas con el total en franja negra, MODERN "Moderno" con franjas por sección), logo tramado (print/LogoRaster.kt, ajuste `ticketLogo`) y código de barras Code 128 de la venta V0123 (`ticketBarcode`; escanearlo en Vender o en el escáner abre la venta). Cotización y factura A4 con el mismo diseño compacto (pdf/DocPdf.kt: una línea por producto, encabezado completo solo en la primera hoja, importes una vez al final con gravado, exento e ITBIS; la factura con e-CF lleva el QR de la DGII). Visor de PDF dentro de la app (ui/screens/PdfViewer.kt; PdfRenderer en Android, PDFBox en la PC) con zoom, hojas, Imprimir (cuadro del sistema), Guardar y Compartir. Compartir la venta: PDF A4, ticket como imagen (print/TicketImage.kt) o texto. Vender en cuadrícula o lista (ajuste local `posView`), Cambiar de negocio (Más en el celular, menú del usuario en la PC), "Entrar con la cuenta de un negocio" en la pantalla de los PIN, F11 en la PC y botones de la venta en una sola fila.

Lo que se pidió:

- **Logo en todo lo impreso**: ticket térmico de 58 y 80 mm en blanco y negro (escala de grises, tramado para que la impresora lo imprima nítido, ancho de 384 y 576 puntos), factura A4 y cotización a color. Hoy solo sale en la cotización.
- **Factura en PDF tamaño A4** para compartir (WhatsApp, correo), además del ticket de 80 mm y del texto; con e-CF lleva el QR, el código de seguridad y la fecha de firma.
- **Entrar con la cuenta de un negocio** desde la pantalla de los PIN cuando el equipo trabaja solo (hoy hay que ir a Trabajo en red).
- **Cambiar de negocio**: atajo en el menú del usuario para pasar a otro negocio de la misma cuenta sin escribir el correo otra vez.
- **Pantalla completa con F11** en Windows y Mac (sin barra de tareas ni barra de título).
- **Vender en cuadrícula o en lista**, con un botón como el de Productos.
- Celular: los botones al pie del detalle de la venta ("Imprimir", "Compartir") parten la palabra en dos líneas; acomodarlos.
- La barra de título de Windows sigue el tema (oscura en modo oscuro): va en la 2.5.
