# Revisión completa de Vitrina POS (v1.22.0) y plan de refuerzo

Fecha: 29/11/2026. Revisión del código de la app (celular y computadora), del núcleo compartido y del servidor de la nube,
pensando en un negocio grande (decenas de miles de productos, cientos de ventas al día) y en cientos de negocios en la misma nube.

## Resumen

La base está bien hecha. Lo más delicado ya tiene protecciones:
- **Ningún e-NCF se repite**: la base no deja guardar dos comprobantes con el mismo número.
- **Cada comprobante se verifica al firmarse.**
- **Las ventas sin conexión no se duplican al reenviarse.**
- **Hay bloqueo por intentos** en los PIN y en las contraseñas.
- **Los respaldos que bajas van cifrados.**
- **98 pruebas automáticas** revisan cada versión antes de publicarla.

Pero encontré **25 puntos para reforzar**: **4 críticos**, **11 altos**, **8 medios** y **2 bajos**. Ninguno se ha visto con tu tienda porque aparecen con más datos, con fallas de red en el peor momento o con muchos negocios.

Los más importantes:
1. **Las copias de seguridad están en el mismo servidor**, y la base central (cuentas, planes, equipos) no tiene copia. Si ese disco falla, se pierde todo.
2. **Envíos y ventas que se pueden duplicar en casos raros** (cortes de internet justo al cobrar o al enviar a la DGII). En facturación electrónica eso deja comprobantes en "Con error" que sí llegaron, o un ticket con un e-NCF que la DGII nunca recibe.
3. **Números e-NCF que nunca se anulan** ante la DGII: los bloques que reserva cada equipo y quedan sin usar.
4. **El crecimiento sin límite**: cada equipo guarda todo el historial, y la app recarga la lista completa de productos con cada venta. Con muchos datos esto produce lentitud y congelamientos, sobre todo en celulares económicos.

Severidad:
- **Crítico**: puede perder datos o dejar mal un comprobante fiscal.
- **Alto**: falla o se pone lento al crecer.
- **Medio**: molesta o es un riesgo menor.
- **Bajo**: detalle.

---

## A. Facturación electrónica

| # | Severidad | Qué pasa | Cuándo | Arreglo |
|---|---|---|---|---|
| A1 | **Crítico** | El mismo comprobante se puede enviar dos veces a la DGII. La segunda vez la DGII responde que ya existe y la app lo marca **"Con error"**, aunque esté aceptado. | Se toca "Enviar ahora" mientras el envío automático está trabajando. O se corta la respuesta de la DGII y se reintenta. | Un solo envío a la vez (candado). Ante "ya existe", buscar su TrackId por e-NCF en la DGII y seguir su estado real. |
| A2 | **Crítico** | Una venta en línea que se corta a mitad se vuelve a hacer "sin conexión" y se firma **otro e-NCF**, pero la nube ya había emitido el primero. El cliente se lleva un ticket con un número que nunca llega a la DGII, y queda un hueco en la secuencia. | Internet inestable justo al cobrar. | Antes de firmar sin conexión por un corte dudoso, preguntar a la nube si la venta llegó. Si no se puede saber, guardarla "por confirmar" y conciliar al volver la red; el número que sobre se anula (A3). |
| A3 | **Alto** | Los números e-NCF que un equipo reservó y no usó **nunca se anulan ante la DGII**. Pasa al cerrar sesión, cambiar de negocio, quitar un equipo o vencer la secuencia. La función para anular existe pero no se usa. | Siempre que sobran números de un bloque (de 50 en 50). | Anulación automática (ANECF) de lo no usado, con registro en Facturación → Secuencias. |
| A4 | **Alto** | Un comprobante **rechazado** por la DGII no tiene salida: queda "Rechazado" y la venta, sin comprobante válido. | Datos del cliente mal escritos, RNC suspendido, etc. | Botón "Volver a emitir" con un e-NCF nuevo (corrigiendo los datos), aviso al administrador y guía de qué hacer. |
| A5 | **Alto** | Una respuesta rara de la DGII (página de mantenimiento, formato inesperado) **detiene el envío de todos los demás comprobantes**. Ese error no se atrapa por documento y corta la vuelta completa, una y otra vez. | Mantenimiento o cambios en la DGII. | Atrapar todo error por documento, seguir con el siguiente, contar intentos y avisar. |
| A6 | **Alto** | En la nube, un negocio **deja de enviar a la DGII sin aviso** cuando hay más de 200 negocios abiertos: se cierra el menos usado y, con él, su envío. | Al crecer a más de 200 negocios. | Envío a la DGII como servicio propio del servidor, por cola, aunque la base del negocio esté cerrada. |
| A7 | Medio (por confirmar) | Las **cantidades con decimales** (venta por peso: 0.375 lb) se escriben con 2 decimales en el XML, pero el monto se calcula con la cantidad completa. El monto no cuadra y la DGII puede rechazarlo. | Colmados y supermercados que venden por peso. | Usar los decimales que permite la DGII y calcular el monto con la misma cantidad escrita. Prueba con el XSD oficial. |
| A8 | Medio | **No se avisa antes de tiempo** que el certificado está por vencer o que la secuencia está por vencer o agotarse. Solo se ve dentro de Facturación, o la venta falla al cobrar ("No quedan números"). | Un día cualquiera, en plena venta. | Aviso en Inicio y correo al dueño a los 30, 15 y 7 días, y al quedar el 10 % de los números. |
| A9 | Medio | Al tomar cada número e-NCF se **recorre toda la tabla de comprobantes**: la consulta no puede usar el índice. Con cientos de miles de comprobantes, cada cobro se vuelve lento. | Al año o dos de uso en un negocio con muchas ventas. | Consulta por rango de e-NCF con índice. |
| A10 | Bajo | Se ignora la respuesta "secuencia no utilizada" del resumen de consumo (RFCE), y el directorio de la DGII se guarda en memoria sin límite. | Rara vez. | Tomar en cuenta esa respuesta y limitar el directorio en memoria. |

## B. Datos, sincronización y la app

| # | Severidad | Qué pasa | Cuándo | Arreglo |
|---|---|---|---|---|
| B1 | **Crítico** | La nube puede **aplicar dos veces la misma venta**. Revisa "¿ya la apliqué?" fuera del candado, así que dos envíos iguales que llegan juntos pasan los dos. | El equipo reintenta mientras la nube todavía procesa el primero (internet lento). | Revisar, aplicar y anotar dentro de la misma transacción. |
| B2 | **Alto** | El **historial de cambios crece para siempre** (unas 10 filas por venta, millones en un año). Un equipo nuevo tarda mucho en bajar los datos y la consulta de cambios se vuelve más lenta cada mes. | Negocios con años de uso. | Compactarlo cada noche (una fila por registro) y añadir su índice. |
| B3 | **Alto** | **Cada equipo guarda todo el historial**, incluido el XML de cada e-CF (unos 8 KB cada uno). Son 1–2 GB al año en el celular. | Negocios con muchas ventas. | En los equipos, solo lo reciente (por ejemplo, 90 días). Lo viejo se pide a la nube al abrirlo. |
| B4 | **Alto** | La app **carga en memoria todos los productos, clientes y cotizaciones**, y **recarga la lista completa de productos con cada venta** (por el cambio de existencia). Con 10–20 mil productos, un celular económico se pone lento o se congela. | Catálogos grandes (supermercados, ferreterías). | Búsquedas y listas leídas por partes desde la base; actualizar solo lo que cambió. |
| B5 | Medio | "Ventas → Todo" y Reportes **cargan todas las ventas y artículos del periodo** y lo recalculan todo con cada venta nueva. | Meses de ventas. | Totales calculados por la base (sumas por grupo) y listas por partes. |
| B6 | Medio | Con internet lento, el cajero **espera hasta 15 segundos** antes de que la venta pase a "sin conexión". | Internet malo. | Si ya se sabe que no hay red, ir directo a "sin conexión"; con red dudosa, menos espera y un respaldo seguro (va junto con A2). |
| B7 | Medio | **Faltan índices** en el número de venta, el cliente de la venta y el producto de cada artículo vendido (kárdex, reportes). | Al crecer. | Una migración con los índices. |
| B8 | Medio | El **caché de fotos guarda hasta 120 imágenes** (unos 100 MB) y puede cerrar la app en celulares con poca memoria. | Catálogos con muchas fotos. | Límite por tamaño (unos 32 MB). |
| B9 | Bajo | Algunos datos propios del equipo se leen de la tabla completa cada vez que se consultan. | Siempre (efecto pequeño). | Leerlos de memoria. |

## C. Servidor de la nube

| # | Severidad | Qué pasa | Cuándo | Arreglo |
|---|---|---|---|---|
| C1 | **Crítico** | Las **copias nocturnas se guardan en el mismo servidor**. La base central en PostgreSQL (cuentas, contraseñas, planes, pagos, equipos, RNC del receptor) **no tiene ninguna copia**. | Falla del disco, borrado por error o servidor comprometido: se pierde todo. | Copias diarias cifradas fuera del servidor (DigitalOcean Spaces), copia de PostgreSQL (pg_dump) y prueba automática de que las copias se pueden restaurar. |
| C2 | **Alto** | Se guardan **30 copias completas por negocio** y el disco se llena al crecer (1.000 negocios × 50 MB × 30 = 1,5 TB). | Con decenas de negocios grandes. | Comprimir y rotar: 7 diarias, 4 semanales y 6 mensuales, fuera del servidor. |
| C3 | **Alto** | **Memoria del servidor**: Java tiene 768 MB. Cada negocio abierto carga en memoria listas que solo sirven a la pantalla, y "Pasar mis datos a la nube" lee hasta 512 MB de una vez. | Varios negocios grandes a la vez, o una subida grande: el servidor se cae. | Modo servidor sin esas listas; las subidas se escriben a disco por partes; ajustar la memoria según el Droplet. |
| C4 | Medio | **Cada pedido consulta PostgreSQL varias veces** (equipo, plan, suscripción, módulos), incluida la espera de cambios de cada equipo cada 25 s. | Muchos equipos conectados. | Guardar esos datos en memoria de 30 a 60 segundos. |
| C5 | Medio | **Abrir la base de un negocio detiene a todos los demás** mientras abre (un candado para todos). | Arranque del servidor, negocios grandes. | Un candado por negocio. |
| C6 | Medio | La **copia nocturna detiene las ventas de ese negocio** mientras copia. | Negocios grandes con ventas de madrugada (24 horas). | Copia en caliente que no bloquea. |
| C7 | Medio | **Nadie avisa** si el servidor se cae, el disco se llena, falla una copia o crecen los errores con la DGII. | Siempre. | Vigilancia externa de `/salud`, correo de alerta al dueño y números de salud en el panel. |
| C8 | Medio | **Fotos sin límite por negocio.** | Abuso o error. | Cuota por plan. |

## D. Pruebas y calidad

| # | Qué falta | Arreglo |
|---|---|---|
| D1 | **Pruebas de carga**: hoy todo se prueba con pocos datos. | Generador de un negocio enorme (50 mil productos, 1 millón de ventas) y de 300 negocios en la nube. Medir con metas: cobrar en menos de 0,3 s, abrir Vender en menos de 1 s, sin congelamientos. |
| D2 | **Pruebas de fallas** de la DGII y de la red: cortes a mitad, respuestas duplicadas, mantenimiento. | Ampliar la DGII simulada con esas fallas (cubre A1, A2, A5). |
| D3 | **Reporte de errores** de la app en los equipos de los clientes: hoy, si algo falla en un celular, no te enteras. | Registro de errores que llega a la nube y se ve en el panel. |

---

## Plan de tareas (por prioridad)

Como en las fases anteriores: cada parte se prueba, se publica como versión y te aviso. Casi todo es por dentro; donde haya algo que se vea (avisos, "Volver a emitir"), te muestro la maqueta antes.

### Fase 2.7 · Blindaje

**2.7a · Datos a salvo** (lo primero: una pérdida de datos no tiene arreglo)
1. Copias cifradas fuera del servidor (Spaces) de cada negocio y de PostgreSQL, con rotación y compresión (C1, C2).
2. Prueba automática de restauración cada noche, y botón "Restaurar" en el panel.
3. Copia en caliente sin detener las ventas (C6).
4. Operaciones sin duplicados en la nube (B1).
5. Subidas grandes a disco por partes y memoria del servidor (C3).

**2.7b · Facturación electrónica firme**
1. Un solo envío a la vez, y recuperar el estado ante "ya existe" (A1).
2. Un error en un comprobante no frena a los demás (A5).
3. Ventas cortadas a mitad: conciliación sin segundo e-NCF (A2).
4. "Volver a emitir" para los rechazados (A4).
5. Anulación automática (ANECF) de los números sin usar (A3).
6. Decimales en cantidades por peso, validados con el XSD (A7).
7. Avisos de certificado y secuencias con 30, 15 y 7 días de anticipación (A8).
8. Consulta rápida del siguiente número (A9), más los detalles de A10.
9. Envío a la DGII en la nube como servicio propio, por cola (A6).
10. DGII simulada con fallas (D2).

**2.7c · Rendimiento y crecimiento**
1. Pruebas de carga con un negocio enorme y 300 negocios (D1), para medir antes y después.
2. Vender, Catálogo y Clientes leídos por partes desde la base, sin recargarlo todo con cada venta (B4).
3. Ventas y Reportes calculados por la base (B5).
4. Índices que faltan (B7).
5. Compactar el historial de cambios (B2).
6. Historial reciente en los equipos; lo viejo, desde la nube (B3).
7. Caché de fotos por tamaño (B8), espera corta sin red (B6) y los detalles de B9.
8. En el servidor: datos en memoria por unos segundos (C4) y un candado por negocio (C5).

**2.7d · Vigilancia**
1. Alertas por correo si el servidor se cae, se llena el disco, falla una copia o hay errores con la DGII (C7).
2. Reporte de errores de la app al panel (D3).
3. Cuota de fotos por plan (C8).

### Después de 2.7 (como antes)
- **2.8 · Cobro del servicio**: avisos de vencimiento del plan, pago en línea y que el pago extienda el plan solo. Necesita los precios.
- **2.9 · Asistente de certificación con la DGII**: el set de pruebas guiado y automático.
- **3.x**: versión de navegador y unión con Factura Pro RD.

### Lo que necesito de ti (para 2.7a)
- **Cuenta de DigitalOcean Spaces**, o permiso para que te guíe a crearla. Las llaves se escriben en el servidor, nunca en el chat.
- **Correo donde quieres recibir las alertas** del servidor (2.7d).

Notas:
- A7 y A3 dependen de reglas exactas de la DGII (decimales permitidos y anulación de rangos). Antes de implementarlos, los confirmo con la documentación oficial que ya está descargada.
- Esta revisión se hizo leyendo el código. Las mediciones reales salen de las pruebas de carga de 2.7c.
