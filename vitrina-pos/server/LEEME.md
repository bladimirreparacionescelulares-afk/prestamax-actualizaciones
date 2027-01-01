# Servidor de Vitrina POS (2.0b)

Servidor en la nube: cuentas, equipos, sesiones, planes con módulos, permisos verificados y una base por negocio.
Usa el mismo núcleo (`:core`) que la app, así que las reglas del negocio (caja, stock, NCF, IMEI, devoluciones…) son las mismas.

## Cómo está hecho

| Pieza | Dónde |
|---|---|
| Cuentas, negocios, planes, suscripciones, equipos, códigos de recuperación | PostgreSQL (`src/main/resources/db/V1__inicial.sql`) |
| Datos de cada negocio (ventas, inventario, caja, e-CF…) | Un archivo por negocio en `DATA_DIR/negocio-N/negocio.db` |
| Respaldos | Cada noche a las 3:00 a. m. (hora de RD) en `DATA_DIR/respaldos/negocio-N/AAAA-MM-DD.db`, 30 días |
| Fotos | `DATA_DIR/negocio-N/images` |

## Sesiones

1. **El dueño autoriza un equipo** con su correo y contraseña → el equipo recibe una llave propia (`deviceId` + `deviceSecret`).
2. **El equipo pide una ficha** de 1 hora con su llave (`/v1/sesion/ficha`). Si el dueño quita el equipo, deja de recibirla.
3. **Cada empleado entra con su PIN** en un equipo autorizado (`/v1/sesion/usuario`) → ficha de usuario de 8 horas.
4. Cada operación lleva la ficha del equipo y la del usuario. El servidor revisa el estado del plan, el módulo, el permiso del usuario,
   y anota en la actividad el usuario y el equipo **verificados** (no los que diga el equipo).

## API (resumen)

| Método y ruta | Para qué |
|---|---|
| `GET /salud` | ¿Está vivo? |
| `POST /v1/cuentas` | Crear cuenta + negocio + administrador (+ autorizar el equipo) |
| `POST /v1/sesion/equipo` | Autorizar un equipo con correo y contraseña |
| `POST /v1/sesion/ficha` | Ficha del equipo (1 h) con su plan y módulos |
| `POST /v1/sesion/usuario` | Entrar con el PIN |
| `POST /v1/sesion/dueno` | Sesión del dueño (30 min) para administrar equipos |
| `POST /v1/operaciones` | Aplicar una operación (idempotente con `opId`) |
| `GET /v1/cambios?desde=N&esperar=1` | Cambios para mantener la copia local al día |
| `GET/PUT /v1/fotos/{nombre}` | Fotos de productos y del taller |
| `GET /v1/equipos`, `POST /v1/equipos/{id}/quitar` | Equipos del negocio |
| `POST /v1/contrasena/olvide` y `/restablecer` | Recuperar la contraseña con un código de 6 números por correo |
| `POST /v1/contrasena/cambiar` | Cambiar la contraseña |
| `/admin/v1/...` | Panel administrativo (con `ADMIN_TOKEN`): negocios, plan, pago, prueba, suspender, módulos extra, equipos, contraseña temporal, respaldo, precios, actividad |
| `POST /admin/v1/entrar`, `GET /admin/v1/seguridad` | Entrar al panel (clave + código de la app si `PANEL_TOTP` está puesta) → sesión de 15 minutos sin uso (máx. 12 h, se renueva en `X-Panel-Sesion`); con el código encendido, la clave sola solo sirve desde el mismo servidor. Tarjeta "Seguridad del panel" y registro de lo que se hizo |

## En el Droplet: instalar, actualizar y volver atrás

| Comando (como root) | Qué hace |
|---|---|
| `curl -fsSL -o instalar.sh https://github.com/bladimirreparacionescelulares-afk/prestamax-actualizaciones/releases/download/vitrina-servidor/instalar.sh && bash instalar.sh` | Primera instalación (se descarga entero y después se ejecuta) |
| `vitrina-actualizar` | Descarga el instalador de la entrega `vitrina-servidor`, revisa su huella (sha256), que llegó completo y que bash lo entiende; solo entonces lo ejecuta |
| `vitrina-revertir` | Vuelve el programa a la versión anterior (los datos no se tocan). Otra vez = regresa a la que tenías |
| `vitrina-revertir --copias` | Lista las copias de la base central hechas antes de cada actualización |
| `vitrina-revertir --base ARCHIVO` | Devuelve la base central a esa copia (pide escribir SI; la base de ese momento queda guardada como `vitrina_antes_FECHA`) |
| `vitrina-copias restaurar-central ARCHIVO` | Abre una copia de la noche de la base central (`.dump` del servidor o `.dump.enc` bajada de Spaces) en una base NUEVA `vitrina_restaurada_FECHA`, sin tocar la de uso. Pide escribir SI y al final muestra los pasos exactos para cambiarla. Para copias de otro servidor, poner su llave en `BACKUP_KEYS_ANTERIORES=` de `/etc/vitrina/vitrina.env` |
| `vitrina-panel-2fa` | Enciende el código del panel: muestra un QR en la pantalla del servidor, se escanea con la app de códigos y se confirma con un código (guarda `PANEL_TOTP` y reinicia). `vitrina-panel-2fa apagar` lo apaga |
| `vitrina-panel-ips 1.2.3.4,5.6.7.0/24` | El panel solo abre desde esas direcciones (`PANEL_IPS`); `vitrina-panel-ips todos` = desde cualquier lugar. Los comandos del servidor siempre pueden |
| `vitrina-llave-apps` | Crea la llave de la firma de las actualizaciones de las apps (una sola vez): muestra la secreta para el secreto `VITRINA_FIRMA_APPS` del ambiente `publicar` de GitHub y la pública para la variable `VITRINA_FIRMA_APPS_PUB`. En el servidor no queda guardada. Desde la versión compilada con la pública, Windows y Mac solo instalan actualizaciones firmadas |

Qué hace cada actualización:

1. Descarga `vitrina-server.tar` de la entrega `vitrina-servidor` y revisa su huella antes de instalar (si justo se está publicando, reintenta).
2. Guarda una copia de la base central (`pg_dump -Fc`) en `/var/lib/vitrina/respaldos/antes-de-actualizar/` (quedan las 5 últimas). Sin copia no actualiza.
3. Instala la versión en su carpeta `/opt/vitrina/versiones/...`; `actual` y `anterior` son enlaces. La anterior no se borra hasta que la nueva funciona.
4. Reinicia y espera hasta 2 minutos a que `/salud` responda. Si no responde, vuelve sola a la versión anterior; si la nueva alcanzó a cambiar la base central (migración), también devuelve la base a la copia del paso 2. Los archivos de cada negocio no se devuelven (tienen sus copias de la noche).
5. Ejecutarla dos veces seguidas con la misma versión no pierde la versión anterior buena.

El instalador y el servidor se publican juntos desde GitHub (flujo "Vitrina POS", opción **servidor**, solo desde la rama
`claude/android-product-catalog-app-oef20t`). Un cambio en `instalar.sh` llega al Droplet cuando se publica el servidor.

Firma opcional (más seguridad, no hace falta para funcionar): crea una llave con `minisign -G -W`, guarda la llave secreta
en el secreto `VITRINA_MINISIGN_KEY` de GitHub y copia la pública a `/etc/vitrina/minisign.pub` en el Droplet. Desde ese
momento el Droplet exige la firma del instalador y del servidor.

## Probarlo en una computadora

```bash
./gradlew :server:installDist
cd server && cp .env.ejemplo .env   # y llena las llaves (openssl rand -base64 32)
docker compose up -d --build
curl http://localhost:8080/salud
```

## Pruebas

`./gradlew :server:test` necesita un PostgreSQL (en GitHub lo pone el flujo). Localmente usa
`TEST_DATABASE_URL=jdbc:postgresql://127.0.0.1:5432/vitrina_test?user=vitrina&password=vitrina`.

## Pendiente para la 2.0d (puesta en marcha)

- Droplet + volumen + PostgreSQL administrado en DigitalOcean, DNS de `api.facturaprord.online` y HTTPS.
- Publicar la imagen desde GitHub y copiar los respaldos nocturnos a Spaces.
