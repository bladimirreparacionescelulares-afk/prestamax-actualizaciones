# Informe de limpieza del código (2 de enero de 2027)

Este informe se hizo sin cambiar nada del código; la parte 1 se hizo después (ver "Parte 1: hecha"). Se revisaron la app (Android, Windows y Mac), el núcleo que comparten, el servidor y las páginas web (panel, Mi cuenta, sitio, tienda, Pedidos).

## En pocas palabras

| Qué se buscó | Qué se encontró | Gravedad |
| --- | --- | --- |
| Código que nadie usa | 65 piezas, unas 300 líneas de 193,000 (0.15 %) | Baja: no se ejecutan, pero confunden |
| Importaciones que sobran | unas 370, en 110 archivos | Muy baja: no cambian nada, es orden |
| Código repetido (copiar y pegar) | 42 bloques, 363 líneas (0.2 %) | Baja |
| Avisos del compilador | 61: 43 íconos y funciones con nombre nuevo, 12 formas viejas de Java, 6 condiciones que siempre dan "sí" | Baja |
| Archivos demasiado grandes | 1 muy grande: el archivo de datos (Repository.kt) con 10,067 líneas; 11 más entre 1,500 y 2,200 | **Media: es el riesgo real de "arreglo aquí y se daña allá"** |
| Código viejo guardado para apps viejas | unos 20 puntos | Ninguna: tiene que quedarse (ver abajo) |

**Conclusión:** el código no está lleno de código encima de código: lo repetido y lo muerto es muy poco. Pero sí hay restos que deberían haberse borrado, y **algunos los dejé yo**. Por ejemplo, al rediseñar el Inicio el 31 de diciembre quedaron sin uso `HeroStat`, `QuickAction`, `todayStats` y `yStats` (del Inicio viejo) y `DeltaLine` (del nuevo). Eso es justo lo que te preocupa, y la regla nueva lo evita.

## 1. Código que nadie usa (se puede borrar)

Funciones, pantallas pequeñas y valores que ya no llama ninguna parte de la app. Las sacó una herramienta, y de la lista se quitaron los datos que lee una página web. **Corrección:** la primera versión de este informe decía que se habían revisado una por una; esa revisión se hizo al empezar la parte 1, y 6 de las 65 no eran para borrar. Los más grandes:

| Pieza | Dónde | Qué era |
| --- | --- | --- |
| `CancelDialog` (35 líneas) | Fiados | Ventana de cancelar un fiado que se reemplazó por otra |
| `DayBars` (28) | Ventas | Gráfico de barras viejo de ventas por día |
| `InlineDigits` (17) | Báscula | Casillas de números que ya no se usan |
| `QuickAction`, `HeroStat` (24) | Inicio | Botones y cifras del Inicio anterior |
| `SoonRow` (10) | Cobros | Fila de "Próximamente" que ya no se muestra |
| `ReceivedPill` (9) | Facturas recibidas | Etiqueta de estado reemplazada |
| `DeltaLine` (8) | Inicio nuevo | Línea de "vs. ayer" que no quedó en el diseño aprobado |
| `salesNonEcf` (8) | Reporte 606 | Cálculo que no se usa en el reporte |

La lista completa está en el anexo.

## 2. Importaciones que sobran

Son líneas al principio de cada archivo que traen herramientas que el archivo ya no usa. No hacen nada ni cambian cómo funciona la app, pero ensucian. Se quitan todas de una vez con una herramienta, sin riesgo.

## 3. Avisos del compilador

- **43 nombres viejos** (íconos que ahora tienen versión "que se voltea en idiomas de derecha a izquierda", una línea divisoria renombrada, una forma de dibujar curvas): se cambian por el nombre nuevo, la pantalla se ve igual.
- **12 formas viejas de Java**: 10 para armar direcciones web (en actualizaciones, DGII, nube y servidor) y 2 de Android y de la computadora. Funcionan, pero Java las va a retirar. Se cambian por la forma nueva.
- **6 condiciones que siempre dan "sí"** (Catálogo ×3, Vender, Recibir mercancía, Configuración): una parte del código pregunta algo que ya siempre es verdad, así que la otra rama nunca se ejecuta. **Hay que revisarlas una por una**: a veces es solo sobra, pero puede esconder algo que no funciona como se pensó.

## 4. Código repetido

Muy poco: 42 bloques cortos (de 8 a 20 líneas) copiados en dos o tres lugares, por ejemplo en las pantallas de facturación (dos partes de la misma pantalla), en la conexión a la nube y en la red local, y en el centro de masajes. Lo peligroso de lo repetido es arreglar una copia y olvidar la otra; con tan pocos casos se unen en una sola pieza sin riesgo.

En las páginas web (panel, Mi cuenta, tienda) casi no hay repetido.

## 5. Archivos demasiado grandes (lo más importante)

| Archivo | Líneas | Qué tiene |
| --- | --- | --- |
| Repository.kt | 10,067 | Casi todo lo que guarda y lee datos: ventas, inventario, fiados, taller, lavadero, masajes, nómina… |
| AppState.kt | 2,203 | El estado de la app y la navegación |
| Api.kt (servidor) | 2,139 | Las rutas del servidor |
| Ops.kt | 1,976 | Los cambios que se envían entre equipos |
| Settings.kt | 1,916 | La configuración |
| PosScreens.kt, ScaleSendScreens.kt, CatalogScreens.kt, Ticket.kt, SalesScreens.kt, DebtScreens.kt, HrScreens.kt | 1,500–1,800 | Pantallas grandes |

Un archivo de 10,000 líneas no está dañado, pero es donde más fácil un cambio para una cosa toca otra sin querer. **Recomendación:** dividir Repository.kt por tema (ventas, inventario, fiados, taller, nómina, etc.), **sin cambiar lo que hace**, un tema a la vez y con todas las pruebas después de cada uno. Ya empezó así: hay partes aparte como FiadosRepo, ShopRepo, DeliveryRepo y PromotionsRepo.

## 6. Lo que se queda a propósito (no se borra)

- **Caminos para equipos con versiones viejas** (unos 20): la app guarda cada cambio (una venta, un ajuste de existencias) como un mensaje que viaja entre equipos y a la nube. Los mensajes guardados de antes no traen los datos nuevos (por ejemplo, la existencia esperada al ajustar, el pago combinado o la foto del empleado), y la app tiene que seguir entendiéndolos para siempre: si se borra eso, al restaurar una copia o al juntar un equipo viejo se pierden o se dañan datos.
- **Datos que solo lee una página web**: por ejemplo, `idleMinutes` y `yourIp` del panel o `leftMin` de las reservas. Parecen sin uso en la app, pero los lee la página.
- **Los estados del candado de los fiados** (`LOCK_REMINDER`, `LOCK_LOCKED`, `LOCK_RELEASED`, `PROVIDER_KNOX`): hoy nadie los usa; están reservados para el bloqueo de equipos de la fase 2 de fiados. (La primera versión decía que ya se comparaban, y no es así.)
- **45 funciones que solo usan las pruebas**: sirven para que las pruebas revisen las cosas por dentro. Se quedan.
- **Las páginas legales del sitio** (términos, privacidad, reembolsos): se abren por su nombre, sí se usan.

## 7. Plan propuesto (cada parte, solo con tu aprobación)

1. **Limpieza sin riesgo:** borrar las 65 piezas sin uso y las importaciones que sobran, y cambiar las 55 formas viejas que marca el compilador. Nada de lo que ves cambia. Todas las pruebas antes de subirlo.
2. **Revisar las 6 condiciones** que siempre dan "sí" y decirte qué era cada una antes de tocarla.
3. **Unir los bloques repetidos** más largos.
4. **Dividir Repository.kt por tema**, poco a poco, sin cambiar lo que hace.
5. **Regla de aquí en adelante:** en cada cambio se borra lo que el cambio reemplaza y te lo digo en el resumen. Y se agrega a la revisión automática de GitHub una prueba que **avise si aparece código sin usar**, para que no se vuelva a acumular.

## Parte 1: hecha (2 de enero de 2027)

- **Borradas 59 de las 65 piezas**, y 2 más que quedaron sin uso al borrar las primeras (`receivedPill` y una lectura que sobraba en Configuración).
- **No se borraron 6:**
  - `LastItemOfProduct` y `StockCountItem` sí se usan: la herramienta se equivocó.
  - `setWashMemberPlates` (cambiar las placas de una membresía del lavadero), `moveBooking` (mover una reserva desde el negocio; hoy solo la mueve el cliente desde su enlace), `setFiadoPhotos` (cambiar las fotos de un fiado) y `spaSlotCheck` (apagar en Nueva cita al terapeuta ocupado) están listas por dentro, pero **no tienen botón**. Falta decidir si se terminan o se borran.
- **Quitadas 389 importaciones** en 114 archivos.
- **Cambiados 25 nombres viejos** que se ven igual (16 íconos, 8 curvas y una línea divisoria).
- **Se quedan 30 avisos a propósito:**
  - 18 del ícono del recibo: con el nombre nuevo cambiaría de color en el menú, porque la app da el color según el ícono.
  - 10 de direcciones web: la forma nueva rechaza direcciones que la de ahora acepta (por ejemplo, con espacios), y eso podría cortar una conexión o una actualización.
  - 2 de Android y de la computadora: funcionan bien y no ganan nada con el cambio.
- **Encontrado después:** `OnboardingScreen`, el asistente viejo del primer uso (unas 130 líneas). No se abre desde la 1.14, cuando se pasó a la cuenta en la nube. No estaba en la lista, así que se dejó hasta decidir.

## Lo que no se revisó en este informe

- Librerías que están en la lista pero ya no se usan, e imágenes sin usar (se pueden revisar en la parte 1).
- El código de las pruebas (tiene unas 30 variables sobrantes, que no afectan la app).
- Las herramientas de armado que marcó Dependabot (ya está anotado como pendiente aparte).

## Anexo: las 65 piezas que marcó la herramienta (antes de la parte 1)

**App (pantallas)** (28): `BottomBar` — ImportScreens.kt:372; `CancelDialog` — FiadoScreens.kt:892; `DayBars` — SalesScreens.kt:785; `DeltaLine` — HomeDashboard.kt:189; `HeroStat` — HomeScreen.kt:260; `InlineDigits` — ScaleScreens.kt:425; `LastItemOfProduct` — WorkshopScreens.kt:122; `Line` — DebtScreens.kt:167; `M` — HrScreens.kt:81; `PersonRow` — PeopleScreens.kt:86; `QuickAction` — HomeScreen.kt:269; `ReceivedPill` — FiscalScreens.kt:896; `SmallPill` — CatalogScreens.kt:1502; `SoonRow` — PayScreens.kt:335; `StockCountItem` — InventoryScreens.kt:801; `UnitField` — Pickers.kt:291; `WelcomeScreen` — StartScreens.kt:70; `confirmClose` — SalesScreens.kt:825; `grey` — HomeDashboard.kt:119; `moduleShown` — AppState.kt:1098; `netText` — SettingsScreens.kt:145; `nudge` — FiadoKit.kt:456; `presentationsOf` — WholesaleScreens.kt:768; `sym` — WashMembers.kt:235; `todayStats` — HomeScreen.kt:104; `usedBytes` — Components.kt:123; `ws` — WashScreens.kt:931; `yStats` — HomeScreen.kt:105

**Núcleo (datos y reglas)** (34): `BLOCK_TITLE` — SpaNoShows.kt:39; `CERT_BOUGHT` — Fiscal.kt:124; `ORIGIN` — Shop.kt:122; `envaseRecent` — EnvasesRepo.kt:190; `fiadoBySale` — FiadosRepo.kt:459; `fiadoProofsPending` — FiadosRepo.kt:464; `fiadosBySale` — FiadosRepo.kt:463; `freqName` — Fiados.kt:449; `freqOne` — Debts.kt:111; `hasRanges` — CertWizard.kt:41; `isFinal` — Fiscal.kt:53; `isSaleDevice` — Delivery.kt:131; `isSerialized` — Repository.kt:170; `isUncertainSale` — Repository.kt:1879; `kindName` — Payments.kt:22; `kindOfFile` — ProductTemplates.kt:177; `lastRaisesFlow` — HrBook.kt:274; `liveDeliveriesAsync` — DeliveryRepo.kt:327; `long` — HrPrivacy.kt:112; `moveBooking` — Repository.kt:8033; `pointsPaidBetween` — LoyaltyRepo.kt:219; `productAreaNow` — Repository.kt:2110; `productByCode` — Repository.kt:7315; `promoById` — PromotionsRepo.kt:127; `promoUsesOfSale` — PromotionsRepo.kt:139; `protocolName` — LiveScale.kt:77; `salesNonEcf` — Dgii606.kt:87; `setFiadoPhotos` — FiadosRepo.kt:570; `setWashMemberPlates` — Repository.kt:7933; `shopMarksAsync` — ShopRepo.kt:372; `spaSlotCheck` — Repository.kt:8232; `supplierItems` — Repository.kt:8536; `unitLabel` — ScanCreate.kt:124; `voucherCashOutsSync` — ChangeVouchersRepo.kt:115

**Servidor** (3): `bookingSlugs` — Control.kt:732; `clearBookingSlug` — Control.kt:733; `setCardMonths` — Control.kt:361
