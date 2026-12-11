# Ideas y pendientes de Vitrina POS

Lista viva de lo que el dueño ha pedido para más adelante y de lo que quedó pendiente en fases anteriores.
Cada vez que se termina una fase se revisa esta lista para decidir qué sigue.

## Ideas del dueño (por hacer)

| # | Idea | Estado | Cuándo |
|---|------|--------|--------|
| 1 | **Pantalla para los clientes en todos los negocios que venden productos** (colmados, ferreterías, tiendas, repuestos…), adaptada a cada tipo de negocio: ofertas, productos, servicios, horario, formas de pago, pedidos por WhatsApp. Lavadero y masajes se quedan como están. | Aprobada la idea, falta maqueta | Después de la báscula y la Guía 1 |
| 2 | Guía de uso: partes 4, 6, 7, 9 y 10 (Guía 2; la 8, Recursos Humanos, ya está). Cada fase nueva agrega o actualiza su sección. | Hecho: las 10 partes tienen sus secciones. Falta "Transferencia" cortada en los botones de pago del abono en celular (detalle de la app) | — |
| 3 | **Rediseño general de las pantallas** (pedido el 4 de diciembre de 2026): revisar pantalla por pantalla en Android y computadora, con capturas y maquetas para aprobar antes de cambiar. | Recomendar cuando lo importante esté cerrado | — |
| 4 | **Áreas dentro de un mismo negocio** (ej.: colmado y ferretería en el mismo local, una sola cuenta y un solo RNC): cada producto y cada caja con su área; ventas, cierre, inventario, ganancias y reportes por área; nombre del área en el ticket. Si son dos RNC distintos, son dos negocios en la misma cuenta (ya existe "Cambiar de negocio"). | Hecho (maqueta aprobada; guía 1.8). Hecho también: "Su compra" en vivo por área (cada TV muestra la compra de la caja de su área) | — |
| 5 | **Vender y cobrar en caja (vendedor y cajero separados)**: el vendedor arma el pedido y lo envía a caja; el cajero lo busca o escanea y cobra; despacho opcional; pedidos que vencen; comisión al vendedor; funciona en red del local y por QR sin internet; llamado en la TV. Opcional por negocio. | Hecho (maqueta aprobada; guía 2.10). Pendiente: el llamado en la TV solo con la nube (la red del local no tiene TV) | — |
| 6 | Fundas y presentaciones: ver la existencia como "2 fundas y 45 unidades", costo por presentación, precio por mayor por cliente, etiqueta de la funda. | Por confirmar con el dueño qué falta | — |
| 7 | **Licencia local** para negocios que no usan la nube: hoy sin cuenta todo queda abierto y gratis. Clave firmada desde el panel (plan, módulos, equipos, vencimiento), revisión sin internet, renovación sola si hay internet (sin subir datos), pago por transferencia/depósito aprobado en el panel o pago único + mantenimiento; aviso de copias de seguridad para uso local. | Explicado al dueño | Cuando lo pida |
| 8 | **Recursos Humanos** (maqueta aprobada): un solo menú con Empleados, Asistencia, Permisos y vacaciones, Comisiones, Nómina, Préstamos y Regalía; empleados sin entrada al programa (sin PIN); ficha con resumen, pagos, permisos, documentos e historial; préstamos en cuotas que se descuentan en la nómina; aumentos; horas extras; nómina semanal; volante por correo y WhatsApp; pedidos de vacaciones desde la sesión del empleado. | Hecho (migración 59; guía 8.1 a 8.3). Pendientes abajo | — |
| 9 | **Báscula Merkato MK-LPS1 (es una Rongta RLS1000)**: el manual completo (33 páginas) confirma que por red/Wi-Fi/RS-232 solo habla con su programa (MK-LPS1: PLU, etiquetas, ajustes); no menciona mandar el peso en vivo a una PC. IP de fábrica 10.0.0.250. El Gestor de PLU tiene: tecla, nombre, PLU, **Código (el mismo del punto de venta)**, tipo de código (20), precio, unidad Lb o PCS(Lb), departamento, días de vencimiento, tara; guarda en un archivo propio (MKPLU_EN / PLU.TXP). Hoy funciona con etiquetas (guía 5.2). Por hacer: (1) "Exportar para la báscula" en el formato del Gestor de PLU; (2) guía paso a paso para esta báscula; (3) peso en vivo solo si el CD trae protocolo. | Esperando del dueño: archivo PLU de ejemplo, foto de una etiqueta impresa, lista de archivos del CD | Cuando el dueño mande lo del CD |
| 10 | **Descarga de Windows sin aviso de amenaza**: el instalador .msi no está firmado y Chrome/Edge/SmartScreen avisan. Opciones: publicar en Microsoft Store (MSIX, sin avisos), o firmar con certificado de firma de código (SSL.com/Sectigo, o Trusted Signing de Microsoft si acepta RD) desde el CI con el secreto en GitHub; mientras tanto, recuadro de ayuda en la página de descarga ("Conservar" → "Más información → Ejecutar de todos modos"). También Google Play para Android. | Explicado al dueño; dejado para después | Cuando lo pida |

## Pendientes técnicos de fases anteriores

- Precio anterior tachado en las ofertas (hoy sale de la oferta por cantidad; falta un campo "precio anterior" en el producto).
- Saldo a favor del cliente (cuando paga de más; hoy queda anotado para revisar).
- Nómina y cédulas en equipos compartidos: pedirlas por sesión según el permiso (Recursos Humanos ya las esconde en pantalla a quien no tiene "Salarios, nómina y préstamos", pero la fila llega a todos los equipos del negocio, salvo al celular personal de un empleado).
- Recursos Humanos, lo que quedó para después:
  - Un "PIN solo para ponchar" para los empleados sin entrada al programa (hoy su asistencia la anota quien maneja Recursos Humanos).
  - El volante por correo va como texto (el servidor no arma el PDF) y solo con la nube; por WhatsApp o en PDF es a un toque por empleado desde el equipo.
  - Licencia médica: no calcula el subsidio del SFS ni descuenta días; las horas extras usan un solo recargo (35 %), sin el 100 % de las horas después de 68 a la semana ni el recargo nocturno.
  - Lo que el empleado paga antes de un préstamo entra como "Otras entradas" en el flujo de dinero y la contabilidad.
  - Recursos Humanos pide internet (como la nómina): no espera en la cola sin conexión.
  - Pantalla.kt (quién cambia la TV) todavía cuenta a los empleados sin entrada como usuarios: en un negocio sin usuarios con PIN que solo tenga empleados sin entrada, la TV pediría un usuario. Cambiar a Hr.loginUsers (no se tocó por estar en otra tarea).
  - Equipos con una versión anterior: en un negocio sin usuarios con PIN, al registrar el primer empleado sin entrada esos equipos pedirían PIN (no saben de "usa el programa"). Actualizar todos los equipos antes de usarlo.
- SaveProduct / SaveClient enviando solo los campos cambiados (para no pisar cambios de otro equipo).
- ~~Tarjetas pasadas al banco con "Mover entre cuentas" en la Fase 1 siguen saliendo como pendientes de depositar.~~ Hecho: al mover desde "Tarjetas por depositar" se marcan como depositados los cobros más viejos que cubre el monto (el último, si cubre al menos la mitad); sale en "Depósitos anteriores" como "Movido", sin comisión ni gasto. Lo que ya estaba así se arregla solo al abrir, sin tocar montos.
- ~~En Reportes del celular, los montos muy grandes se cortan en las tarjetas de arriba.~~ Hecho: las cuatro cifras se achican juntas. También: el nombre largo del puerto de la báscula (y cualquier lista desplegable) termina en "…", y los títulos como "Editar producto" se achican un poco antes de cortarse.
- ~~Pantalla para clientes: cambiar el orden de las tarjetas.~~ Hecho: flechas para subir y bajar en la configuración; la TV las muestra en ese orden ("Su compra" sigue saliendo arriba mientras se cobra).
- ~~Teclas F8, F9, F10 y F12 solo en la computadora.~~ Hecho: también en Android con teclado físico (tabletas), sin afectar el lector de códigos.
- Probar con equipos y claves reales: báscula, Azul (cobro con tarjeta guardada), PayPal (cuenta guardada), factura con dos tasas de ITBIS en certificación DGII, actualizador de Windows, segundo monitor.
- Instalador de Mac con chip Apple de la 1.81.0 (GitHub no tenía máquinas).
- Panel de Vitrina: activar el módulo "pantalla" en los planes que correspondan.
