#!/usr/bin/env bash
# Instalador del servidor de Vitrina POS en un Droplet con Ubuntu 24.04.
# La primera vez se pega en la consola del Droplet (como root). Primero se descarga entero y después se ejecuta:
#   curl -fsSL -o instalar.sh https://github.com/bladimirreparacionescelulares-afk/prestamax-actualizaciones/releases/download/vitrina-servidor/instalar.sh && bash instalar.sh
# Después, para actualizar, basta con:  vitrina-actualizar
# Y si una actualización sale mal:      vitrina-revertir
# Se puede volver a ejecutar: actualiza el servidor y conserva las llaves, los datos y la versión anterior.
#
# Cómo cuida el servidor al actualizar:
#  - descarga el servidor de la entrega "vitrina-servidor" de GitHub y revisa su huella (sha256) antes de instalarlo;
#  - antes de reiniciar guarda una copia de la base central (pg_dump) en /var/lib/vitrina/respaldos/antes-de-actualizar
#    (se quedan las 5 últimas);
#  - cada versión queda en su carpeta (/opt/vitrina/versiones/...); "actual" y "anterior" son enlaces a ellas, y la
#    anterior no se borra hasta que la nueva responde bien;
#  - si la nueva no responde en 2 minutos, vuelve sola a la anterior.
#
# Todo el trabajo está dentro de la función "principal", que se llama en la última línea: si la descarga de este
# archivo llegara cortada, bash no ejecuta nada (la función queda incompleta y no se entiende).
set -euo pipefail

DOMINIO="${DOMINIO:-api.facturaprord.online}"
# Página pública de reservas en línea (lavadero y masajes). Necesita un registro DNS tipo A que apunte a este servidor.
RESERVAS="${RESERVAS:-reservas.${DOMINIO#api.}}"
REPO="bladimirreparacionescelulares-afk/prestamax-actualizaciones"
DESCARGA="https://github.com/$REPO/releases/download/vitrina-servidor"
ENVF=/etc/vitrina/vitrina.env
DATOS=/var/lib/vitrina
APP=/opt/vitrina
VERS=$APP/versiones
# Copias de la base central hechas justo antes de cada actualización (solo root las puede leer).
COPIAS_BASE=$DATOS/respaldos/antes-de-actualizar
# Opcional: si existe esta llave pública, además de la huella se exige la firma (minisign) de lo descargado.
LLAVE_FIRMA=/etc/vitrina/minisign.pub
CANDADO=/run/vitrina-actualizar.lock
TMP=""

paso() { printf '\n\033[1;32m==> %s\033[0m\n' "$*"; }
aviso() { printf '\033[1;33m%s\033[0m\n' "$*"; }
falla() { printf '\n\033[1;31m%s\033[0m\n' "$*"; }

limpiar() {
  [ -n "$TMP" ] && rm -rf "$TMP"
  # El vigía se pausa mientras se cambia de versión (para que no reinicie a mitad); aquí se vuelve a encender.
  systemctl start vitrina-vigia.timer >/dev/null 2>&1 || true
}

# Espera hasta 2 minutos a que el servidor responda en /salud y sigue respondiendo unos segundos después.
esperar_salud() {
  local fin=$((SECONDS + 120))
  printf 'Esperando a que arranque'
  while [ "$SECONDS" -lt "$fin" ]; do
    if systemctl is-active --quiet vitrina && curl -fs -m 5 http://127.0.0.1:8080/salud >/dev/null; then
      sleep 5
      if systemctl is-active --quiet vitrina && curl -fs -m 5 http://127.0.0.1:8080/salud >/dev/null; then echo; return 0; fi
    fi
    printf '.'; sleep 3
  done
  echo
  return 1
}

# Cambia un enlace (actual o anterior) de una sola vez, sin un momento en que no exista.
enlazar() { ln -sfn "$2" "$APP/$1.nuevo" && mv -Tf "$APP/$1.nuevo" "$APP/$1"; }
# Carpeta a la que apunta "actual" o "anterior" (vacío si no hay).
destino() { if [ -L "$APP/$1" ] && [ -d "$APP/$1" ]; then readlink -f "$APP/$1"; fi; }
# Número de la última migración aplicada a la base central (0 si todavía no hay tablas).
version_esquema() { sudo -u postgres psql -d vitrina -tAc "SELECT coalesce(max(version),0) FROM esquema" 2>/dev/null | tr -d '[:space:]' || true; }

# Instala un comando en /usr/local/bin sin escribir encima del archivo viejo: se escribe aparte y se cambia de una vez.
# Importa porque vitrina-actualizar puede estar ejecutándose en este momento (bash lee el archivo mientras avanza).
poner_comando() { local f="/usr/local/bin/$1"; cat > "$f.nuevo" && chmod 755 "$f.nuevo" && mv -f "$f.nuevo" "$f"; }

# Revisa la firma opcional (minisign) de un archivo descargado, solo si el dueño creó la llave pública.
revisar_firma() {
  [ -f "$LLAVE_FIRMA" ] || return 0
  curl -fsSL --retry 3 --retry-delay 5 -o "$1.minisig" "$2.minisig" || { falla "Falta la firma de $(basename "$1") en la entrega."; return 1; }
  minisign -Vq -p "$LLAVE_FIRMA" -m "$1" -x "$1.minisig" || { falla "La firma de $(basename "$1") no es válida."; return 1; }
}

principal() {
[ "$(id -u)" = 0 ] || { echo "Ejecuta esto como root"; exit 1; }
export DEBIAN_FRONTEND=noninteractive
# Una sola actualización (o vuelta atrás) a la vez.
exec 9>"$CANDADO"
flock -n 9 || { echo "Ya hay una actualización o una vuelta atrás en curso. Espera a que termine."; exit 1; }
trap limpiar EXIT

paso "1/8 Programas del sistema (Java, PostgreSQL, Caddy, cortafuegos)"
apt-get update -q
apt-get install -y -q openjdk-17-jre-headless postgresql caddy ufw fail2ban curl openssl qrencode unattended-upgrades
systemctl enable --now postgresql fail2ban

paso "2/8 Memoria de apoyo (swap de 2 GB)"
if ! swapon --show | grep -q /swapfile; then
  fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
  grep -q /swapfile /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

paso "3/8 Cortafuegos: solo SSH, HTTP y HTTPS"
ufw allow OpenSSH >/dev/null
ufw allow 80/tcp >/dev/null
ufw allow 443/tcp >/dev/null
ufw --force enable >/dev/null

paso "4/8 Llaves y base de datos (se crean aquí y no salen del servidor)"
id vitrina >/dev/null 2>&1 || useradd --system --home "$APP" --shell /usr/sbin/nologin vitrina
mkdir -p /etc/vitrina "$DATOS" "$APP"
chown vitrina:vitrina "$DATOS"
chmod 700 "$DATOS"
NUEVO=0
if [ ! -f "$ENVF" ]; then
  NUEVO=1
  DBPASS=$(openssl rand -hex 24)
  cat > "$ENVF" <<EOF
DATABASE_URL=jdbc:postgresql://127.0.0.1:5432/vitrina?user=vitrina&password=$DBPASS
DB_PASSWORD=$DBPASS
DATA_DIR=$DATOS
HOST=127.0.0.1
PORT=8080
TOKEN_SECRET=$(openssl rand -base64 32)
MASTER_KEY=$(openssl rand -base64 32)
ADMIN_TOKEN=$(openssl rand -hex 32)
TRIAL_PLAN=pro
TRIAL_DAYS=14
RESEND_API_KEY=
MAIL_FROM=Vitrina POS <no-responder@facturaprord.online>
EOF
fi
# Llave de las copias de seguridad (2.7a): cifra las copias que salen del servidor. Se crea una sola vez.
if ! grep -q '^BACKUP_KEY=' "$ENVF"; then
  echo "BACKUP_KEY=$(openssl rand -base64 32)" >> "$ENVF"
fi
# Dirección pública de las reservas en línea (se agrega una vez; se puede cambiar a mano en el archivo).
if ! grep -q '^RESERVAS_URL=' "$ENVF"; then
  echo "RESERVAS_URL=https://$RESERVAS" >> "$ENVF"
fi
chown root:vitrina "$ENVF"
chmod 640 "$ENVF"
DBPASS=$(sed -n 's/^DB_PASSWORD=//p' "$ENVF")
if ! sudo -u postgres psql -tAc "SELECT 1 FROM pg_roles WHERE rolname='vitrina'" | grep -q 1; then
  sudo -u postgres psql -qc "CREATE ROLE vitrina LOGIN PASSWORD '$DBPASS'"
fi
if ! sudo -u postgres psql -tAc "SELECT 1 FROM pg_database WHERE datname='vitrina'" | grep -q 1; then
  sudo -u postgres createdb -O vitrina vitrina
fi

paso "5/8 Descargando el servidor de Vitrina POS y revisando que llegó completo"
if [ -f "$LLAVE_FIRMA" ]; then apt-get install -y -q minisign >/dev/null; fi
TMP=$(mktemp -d)
# Se descarga de la entrega "vitrina-servidor" de GitHub (no de una rama). La huella (sha256) se revisa antes de
# instalar. Si justo se está publicando una versión, el archivo y su huella pueden no cuadrar un momento: se reintenta.
SUMA=""
for intento in 1 2 3; do
  if curl -fsSL --retry 3 --retry-delay 5 -o "$TMP/vitrina-server.tar" "$DESCARGA/vitrina-server.tar" &&
     curl -fsSL --retry 3 --retry-delay 5 -o "$TMP/vitrina-server.tar.sha256" "$DESCARGA/vitrina-server.tar.sha256"; then
    SUMA=$(tr -d '[:space:]' < "$TMP/vitrina-server.tar.sha256" | cut -c1-64)
    if [ "${#SUMA}" = 64 ] && echo "$SUMA  $TMP/vitrina-server.tar" | sha256sum -c --quiet - >/dev/null 2>&1; then break; fi
    aviso "La huella del servidor descargado no coincide (intento $intento de 3)."
  else
    aviso "No se pudo descargar el servidor (intento $intento de 3)."
  fi
  SUMA=""
  [ "$intento" = 3 ] || sleep 20
done
if [ -z "$SUMA" ]; then
  falla "No se pudo descargar el servidor completo. No se cambió nada; intenta de nuevo en unos minutos."
  exit 1
fi
revisar_firma "$TMP/vitrina-server.tar" "$DESCARGA/vitrina-server.tar" || { falla "No se cambió nada."; exit 1; }
# La lista va a un archivo: con "tar | grep -q" y pipefail, grep termina en cuanto lo encuentra, tar recibe SIGPIPE y la
# revisión fallaba aunque el programa sí venía (pasó con el servidor de la 1.89.0).
tar -tf "$TMP/vitrina-server.tar" > "$TMP/contenido.txt" || { falla "El archivo del servidor está dañado. No se cambió nada."; exit 1; }
grep -qx 'vitrina-server/bin/vitrina-server' "$TMP/contenido.txt" || { falla "El archivo del servidor no trae el programa. No se cambió nada."; exit 1; }

paso "6/8 Comandos del servidor y HTTPS con candado para $DOMINIO"
cat > /etc/caddy/Caddyfile <<EOF
$DOMINIO {
    encode gzip
    # Tope de tamaño de lo que se recibe (seguridad): nadie tumba el servidor con un envío de varios GB.
    request_body {
        max_size 600MB
    }
    reverse_proxy 127.0.0.1:8080
}

# Reservas en línea: si el DNS de $RESERVAS todavía no apunta aquí, Caddy lo reintenta solo (lo demás sigue funcionando).
$RESERVAS {
    encode gzip
    # Tope de tamaño de lo que se recibe (seguridad): nadie tumba el servidor con un envío de varios GB.
    request_body {
        max_size 600MB
    }
    reverse_proxy 127.0.0.1:8080
}
EOF
# Página web de Vitrina POS en su dominio propio (si ya se configuró con vitrina-sitio).
SITIO_HOST=$( (grep -s '^SITIO_HOST=' /etc/vitrina/sitio.conf || true) | cut -d= -f2- | tr -d ' ')
if [ -n "$SITIO_HOST" ]; then
cat >> /etc/caddy/Caddyfile <<EOF

# Página web pública de Vitrina POS.
$SITIO_HOST, www.$SITIO_HOST {
    encode gzip
    # Tope de tamaño de lo que se recibe (seguridad): nadie tumba el servidor con un envío de varios GB.
    request_body {
        max_size 600MB
    }
    reverse_proxy 127.0.0.1:8080
}
EOF
fi
systemctl enable caddy >/dev/null
systemctl restart caddy

# Comando para actualizar después: "vitrina-actualizar".
# Descarga el instalador entero a un archivo, lo revisa y solo entonces lo ejecuta (nunca "curl | bash").
poner_comando vitrina-actualizar <<'ACTUALIZAR'
#!/usr/bin/env bash
# Actualiza el servidor de Vitrina POS:
#  1) descarga el instalador completo a un archivo (no se ejecuta nada mientras baja);
#  2) revisa que llegó entero: su huella (sha256) publicada en la entrega, que empieza y termina como debe y que
#     bash lo entiende; y su firma, si existe la llave /etc/vitrina/minisign.pub (opcional);
#  3) solo entonces lo ejecuta. Si algo no cuadra, no cambia nada.
# Todo va entre llaves: bash lo lee completo antes de empezar, aunque el archivo se reemplace mientras corre.
{
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "Ejecuta esto como root"; exit 1; }
REPO="bladimirreparacionescelulares-afk/prestamax-actualizaciones"
ENTREGA="https://github.com/$REPO/releases/download/vitrina-servidor"
# Solo para entregas viejas que todavía no traen el instalador (se publican con el flujo de GitHub, opción "servidor").
RAMA="https://raw.githubusercontent.com/$REPO/claude/android-product-catalog-app-oef20t/vitrina-pos/server/instalar.sh"
LLAVE=/etc/vitrina/minisign.pub
FIN='# FIN DEL INSTALADOR DE VITRINA POS'
D=$(mktemp -d)
trap 'rm -rf "$D"' EXIT
bajar() { curl -fsSL --retry 3 --retry-delay 5 -o "$2" "$1"; }
mal() { printf '\033[1;31m%s No se cambió nada.\033[0m\n' "$*"; exit 1; }

# ¿La entrega trae la huella del instalador? (404 = entrega vieja, sin instalador)
CODIGO=$(curl -sSL -o /dev/null -w '%{http_code}' --retry 3 --retry-delay 5 "$ENTREGA/instalar.sh.sha256" || true)
if [ "$CODIGO" = 200 ]; then
  bajar "$ENTREGA/instalar.sh" "$D/instalar.sh" || mal "No se pudo descargar el instalador."
  bajar "$ENTREGA/instalar.sh.sha256" "$D/instalar.sh.sha256" || mal "No se pudo descargar la huella del instalador."
  H=$(tr -d '[:space:]' < "$D/instalar.sh.sha256" | cut -c1-64)
  if [ "${#H}" != 64 ] || ! echo "$H  $D/instalar.sh" | sha256sum -c --quiet - >/dev/null 2>&1; then
    mal "El instalador descargado no coincide con su huella (quizá se está publicando ahora). Intenta en unos minutos."
  fi
  if [ -f "$LLAVE" ]; then
    command -v minisign >/dev/null || mal "Existe $LLAVE pero falta el programa minisign (apt-get install minisign)."
    bajar "$ENTREGA/instalar.sh.minisig" "$D/instalar.sh.minisig" || mal "Falta la firma del instalador en la entrega."
    minisign -Vq -p "$LLAVE" -m "$D/instalar.sh" -x "$D/instalar.sh.minisig" || mal "La firma del instalador no es válida."
  fi
elif [ "$CODIGO" = 404 ]; then
  [ ! -f "$LLAVE" ] || mal "La entrega no trae el instalador firmado."
  echo "Aviso: la entrega del servidor todavía no trae el instalador; se usa el de la rama del proyecto."
  echo "       (Se corrige solo la próxima vez que se publique el servidor desde GitHub.)"
  bajar "$RAMA" "$D/instalar.sh" || mal "No se pudo descargar el instalador."
else
  mal "No se pudo conectar con GitHub (respuesta: ${CODIGO:-ninguna}). Revisa el internet del servidor."
fi

# Que esté completo: empieza como un programa de bash, termina con su marca de final y bash lo entiende entero.
[ -s "$D/instalar.sh" ] || mal "El instalador llegó vacío."
[ "$(head -n1 "$D/instalar.sh")" = '#!/usr/bin/env bash' ] || mal "El instalador no empieza como debe."
[ "$(grep -v '^[[:space:]]*$' "$D/instalar.sh" | tail -n1)" = "$FIN" ] || mal "El instalador llegó cortado."
bash -n "$D/instalar.sh" || mal "El instalador tiene errores."
bash "$D/instalar.sh" "$@"
exit
}
ACTUALIZAR

# Comando para volver atrás: "vitrina-revertir" (el programa) y "vitrina-revertir --base ARCHIVO" (la base central).
poner_comando vitrina-revertir <<'REVERTIR'
#!/usr/bin/env bash
# Vuelve atrás el servidor de Vitrina POS.
#   vitrina-revertir                 Vuelve el programa a la versión anterior (los datos no se tocan).
#                                    Si lo ejecutas otra vez, regresa a la que tenías (se intercambian).
#   vitrina-revertir --copias        Muestra las copias de la base central hechas antes de cada actualización.
#   vitrina-revertir --base ARCHIVO  Devuelve la base central (cuentas, planes, equipos) a esa copia.
#                                    Se pierde lo que cambió en la base central después de la copia.
#                                    Los datos de cada negocio (ventas, inventario…) no se tocan.
set -euo pipefail
APP=/opt/vitrina
COPIAS=/var/lib/vitrina/respaldos/antes-de-actualizar
[ "$(id -u)" = 0 ] || { echo "Ejecuta esto como root"; exit 1; }
if [ -z "${VITRINA_EN_ACTUALIZACION:-}" ]; then
  exec 9>/run/vitrina-actualizar.lock
  flock -n 9 || { echo "Hay una actualización en curso. Espera a que termine."; exit 1; }
fi
verde() { printf '\033[1;32m%s\033[0m\n' "$*"; }
rojo() { printf '\033[1;31m%s\033[0m\n' "$*"; }
salud() {
  local fin=$((SECONDS + 120))
  printf 'Esperando a que arranque'
  while [ "$SECONDS" -lt "$fin" ]; do
    if systemctl is-active --quiet vitrina && curl -fs -m 5 http://127.0.0.1:8080/salud >/dev/null; then echo; return 0; fi
    printf '.'; sleep 3
  done
  echo; return 1
}
enlazar() { ln -sfn "$2" "$APP/$1.nuevo" && mv -Tf "$APP/$1.nuevo" "$APP/$1"; }
destino() { if [ -L "$APP/$1" ] && [ -d "$APP/$1" ]; then readlink -f "$APP/$1"; fi; }
copias() { find "$COPIAS" -maxdepth 1 -name 'vitrina-*.dump' 2>/dev/null | sort -r; }

restaurar_base() {
  local f=$1 t pg
  t=$(date +%Y%m%d%H%M%S)
  [ -s "$f" ] || { rojo "No existe la copia $f"; return 1; }
  pg_restore -l "$f" >/dev/null 2>&1 || { rojo "La copia $f está dañada; no se tocó la base."; return 1; }
  # PostgreSQL lee la copia desde una carpeta temporal suya (la de las copias solo la abre root).
  pg=$(mktemp -d); cp "$f" "$pg/copia.dump"; chown -R postgres "$pg"
  systemctl stop vitrina
  sudo -u postgres psql -qtAc "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='vitrina' AND pid<>pg_backend_pid()" >/dev/null
  # La base de ahora no se borra: se le cambia el nombre (vitrina_antes_FECHA) por si hace falta.
  if ! sudo -u postgres psql -qc "ALTER DATABASE vitrina RENAME TO vitrina_antes_$t"; then
    rm -rf "$pg"; systemctl start vitrina
    rojo "No se pudo apartar la base de ahora; no se tocó nada."
    return 1
  fi
  if sudo -u postgres createdb -O vitrina vitrina &&
     sudo -u postgres pg_restore --exit-on-error --single-transaction -d vitrina "$pg/copia.dump"; then
    rm -rf "$pg"
    verde "Base central devuelta a la copia $(basename "$f")."
    echo "La base que había quedó guardada como vitrina_antes_$t. Cuando todo esté bien, bórrala con:"
    echo "  sudo -u postgres dropdb vitrina_antes_$t"
  else
    rm -rf "$pg"
    sudo -u postgres dropdb --if-exists vitrina || true
    sudo -u postgres psql -qc "ALTER DATABASE vitrina_antes_$t RENAME TO vitrina"
    rojo "No se pudo devolver la base; quedó como estaba."
    systemctl start vitrina
    return 1
  fi
  systemctl start vitrina
}

case "${1:-}" in
  --copias)
    echo "Copias de la base central hechas antes de actualizar (la primera es la más reciente):"
    copias | sed 's/^/  /'
    ;;
  --base)
    F=${2:-}
    if [ -z "$F" ]; then
      echo "Uso: vitrina-revertir --base ARCHIVO   (estas son las copias, la primera es la más reciente):"
      copias | sed 's/^/  /'
      exit 1
    fi
    if [ "${3:-}" != "--si" ]; then
      echo "Esto devuelve la base central a la copia $(basename "$F")."
      echo "Lo que cambió en cuentas, planes y equipos después de esa copia se pierde."
      read -rp "Escribe SI para continuar: " R
      [ "$R" = "SI" ] || { echo "No se cambió nada."; exit 1; }
    fi
    restaurar_base "$F"
    if salud; then verde "Listo: el servidor responde."; else rojo "El servidor no responde. Mira el motivo con: journalctl -u vitrina -n 50"; exit 1; fi
    ;;
  "")
    ACT=$(destino actual); ANT=$(destino anterior)
    [ -n "$ANT" ] || { rojo "No hay una versión anterior guardada."; exit 1; }
    echo "Versión en uso:     $(basename "${ACT:-ninguna}")"
    echo "Se vuelve a:        $(basename "$ANT")"
    enlazar actual "$ANT"
    if [ -n "$ACT" ]; then enlazar anterior "$ACT"; fi
    systemctl restart vitrina
    if salud; then
      verde "Listo: el servidor funciona con la versión anterior. Los datos no se tocaron."
      echo "Para regresar a la versión que tenías, ejecuta vitrina-revertir otra vez."
    else
      rojo "La versión anterior no responde. Mira el motivo con: journalctl -u vitrina -n 50"
      echo "Si la actualización cambió la base central y la versión anterior no la entiende, devuelve también la base"
      echo "a la copia hecha antes de actualizar:"
      U=$(copias | head -n1)
      echo "  vitrina-revertir --base ${U:-ARCHIVO}"
      exit 1
    fi
    ;;
  *)
    echo "Uso: vitrina-revertir  |  vitrina-revertir --copias  |  vitrina-revertir --base ARCHIVO"
    exit 1
    ;;
esac
REVERTIR

# Comando para los datos de la página web (nombre legal, RNC, contacto y dominio): "vitrina-sitio". Son datos públicos.
poner_comando vitrina-sitio <<'SITIO'
#!/usr/bin/env bash
set -euo pipefail
F=/etc/vitrina/sitio.conf
[ "$(id -u)" = 0 ] || { echo "Ejecuta esto como root"; exit 1; }
touch "$F"; chmod 644 "$F"
actual() { grep -s "^$1=" "$F" | cut -d= -f2- || true; }
printf '\n\033[1;32mDatos de la página web de Vitrina POS\033[0m\n'
echo "Salen en la página para tus clientes y para el banco. Dale Enter para dejar lo que ya está [entre corchetes]; escribe un guion (-) para borrarlo."
pedir() { local v; read -rp "$2 [$(actual "$1")]: " v; v=$(printf '%s' "$v" | tr -d '\r'); [ -n "$v" ] || v=$(actual "$1"); [ "$v" != "-" ] || v=""; printf '%s=%s\n' "$1" "$v"; }
TMP=$(mktemp)
{
  pedir SITIO_NOMBRE "Nombre legal (como en el RNC)"
  pedir SITIO_RNC "RNC o cédula"
  pedir SITIO_DIRECCION "Dirección"
  pedir SITIO_WHATSAPP "WhatsApp (ej. 809-555-1234)"
  pedir SITIO_CORREO "Correo de soporte"
  pedir SITIO_HORARIO "Horario (ej. Lunes a sábado, 8:00 a. m. a 6:00 p. m.)"
  pedir SITIO_CIUDAD "Ciudad de los tribunales [Santo Domingo, Distrito Nacional]"
  pedir SITIO_HOST "Dominio propio sin www (ej. vitrinapos.com.do; vacío si todavía no tienes)"
  pedir SITIO_ADS "Google Ads: etiqueta de Google (ej. GTM-ABCD1234 o AW-123456789/AbCdEfGh; vacío si no usas anuncios)"
} > "$TMP"
mv "$TMP" "$F"; chmod 644 "$F"
A=$(actual SITIO_ADS | tr -d ' ')
if [ -n "$A" ] && ! printf '%s' "$A" | grep -Eq '^(AW-[0-9]{6,14}(/[A-Za-z0-9_-]{1,60})?|(GTM|GT|G)-[A-Z0-9]{4,14})$'; then
  echo "Ojo: la etiqueta de Google Ads no se entiende (debe verse como GTM-ABCD1234 o AW-123456789/AbCdEfGh). La página no la usa hasta que la corrijas."
fi
H=$(actual SITIO_HOST | tr -d ' ')
if [ -n "$H" ] && ! grep -q "^$H, www.$H" /etc/caddy/Caddyfile; then
  printf '\n# Página web pública de Vitrina POS.\n%s, www.%s {\n    encode gzip\n    request_body {\n        max_size 600MB\n    }\n    reverse_proxy 127.0.0.1:8080\n}\n' "$H" "$H" >> /etc/caddy/Caddyfile
  systemctl reload caddy || systemctl restart caddy
  echo "Dominio agregado: en tu proveedor del dominio, crea registros A de $H y www.$H hacia la IP de este servidor."
fi
echo "Listo. La página ya muestra los datos nuevos."
if [ -n "$H" ]; then echo "Ábrela en: https://$H (cuando el dominio apunte a este servidor)"; fi
echo "También se ve siempre en el dominio de la nube, agregando /sitio al final."
SITIO

# Comando para configurar las copias fuera del servidor: "vitrina-copias" (pide las llaves de Spaces aquí, no en el chat).
poner_comando vitrina-copias <<'COPIAS'
#!/usr/bin/env bash
set -euo pipefail
ENVF=/etc/vitrina/vitrina.env
[ "$(id -u)" = 0 ] || { echo "Ejecuta esto como root"; exit 1; }

# vitrina-copias restaurar-central ARCHIVO
# Abre una copia de la base central (cuentas, planes, equipos) en una base NUEVA para revisarla.
# Nunca reemplaza la base en uso: al final dice los pasos exactos para cambiarla, si de verdad hace falta.
# ARCHIVO: una copia del servidor (.dump, en /var/lib/vitrina/respaldos/central) o una bajada de Spaces (.dump.enc).
if [ "${1:-}" = "restaurar-central" ]; then
  F=${2:-}
  if [ -z "$F" ]; then
    echo "Uso: vitrina-copias restaurar-central ARCHIVO"
    echo "ARCHIVO es una copia .dump de este servidor o una .dump.enc bajada de Spaces (carpeta central/)."
    echo "Copias de la base central en este servidor (la primera es la más reciente):"
    ls -1t /var/lib/vitrina/respaldos/central/*.dump 2>/dev/null | sed 's/^/  /' || true
    exit 1
  fi
  [ -s "$F" ] || { echo "No existe el archivo $F"; exit 1; }
  T=$(date +%Y%m%d%H%M%S)
  NUEVA="vitrina_restaurada_$T"
  TRAB=$(mktemp -d)
  trap 'rm -rf "$TRAB"' EXIT
  case "$F" in
    *.enc)
      echo "Abriendo la copia cifrada con las llaves de este servidor…"
      # Las llaves se pasan al programa sin mostrarlas.
      if ! env BACKUP_KEY="$(sed -n 's/^BACKUP_KEY=//p' "$ENVF")" MASTER_KEY="$(sed -n 's/^MASTER_KEY=//p' "$ENVF")" \
           BACKUP_KEYS_ANTERIORES="$(sed -n 's/^BACKUP_KEYS_ANTERIORES=//p' "$ENVF")" \
           java -cp "/opt/vitrina/actual/lib/*" com.vitrinapos.server.CopiasCliKt descifrar "$F" "$TRAB/copia.dump"; then
        echo "No se pudo abrir la copia. No se cambió nada."
        echo "Si la copia es de otro servidor, agrega su llave de copias al final de $ENVF así:"
        echo "  BACKUP_KEYS_ANTERIORES=LLAVE_DEL_OTRO_SERVIDOR"
        echo "y vuelve a ejecutar este comando."
        exit 1
      fi
      ;;
    *) cp "$F" "$TRAB/copia.dump" ;;
  esac
  if ! pg_restore -l "$TRAB/copia.dump" >/dev/null 2>&1; then
    echo "La copia está dañada o no es de la base central. No se cambió nada."
    exit 1
  fi
  echo
  echo "Esto crea una base NUEVA llamada $NUEVA con el contenido de la copia $(basename "$F")."
  echo "La base en uso (vitrina) NO se toca y el servidor sigue funcionando."
  read -rp "Escribe SI para continuar: " R
  [ "$R" = "SI" ] || { echo "No se cambió nada."; exit 1; }
  # PostgreSQL lee la copia desde la carpeta temporal.
  chown -R postgres "$TRAB"
  sudo -u postgres createdb -O vitrina "$NUEVA"
  if ! sudo -u postgres pg_restore --exit-on-error --single-transaction -d "$NUEVA" "$TRAB/copia.dump"; then
    sudo -u postgres dropdb --if-exists "$NUEVA" || true
    echo "No se pudo cargar la copia. No se cambió nada."
    exit 1
  fi
  printf '\n\033[1;32mListo: la copia quedó en la base nueva %s. La base en uso no se tocó.\033[0m\n\n' "$NUEVA"
  echo "1) Revísala, por ejemplo cuántos negocios tiene:"
  echo "     sudo -u postgres psql -d $NUEVA -c \"SELECT count(*) FROM negocio\""
  echo
  echo "2) SOLO si de verdad hay que usarla en lugar de la de ahora (se pierde lo que cambió en"
  echo "   cuentas, planes y equipos después de la copia), ejecuta estos pasos en orden:"
  echo "     systemctl stop vitrina-vigia.timer"
  echo "     systemctl stop vitrina"
  echo "     sudo -u postgres psql -c \"ALTER DATABASE vitrina RENAME TO vitrina_antes_$T\""
  echo "     sudo -u postgres psql -c \"ALTER DATABASE $NUEVA RENAME TO vitrina\""
  echo "     systemctl start vitrina"
  echo "     systemctl start vitrina-vigia.timer"
  echo "   La base de antes queda guardada como vitrina_antes_$T. Cuando todo esté bien, bórrala con:"
  echo "     sudo -u postgres dropdb vitrina_antes_$T"
  echo
  echo "3) Si no la necesitas, bórrala con:"
  echo "     sudo -u postgres dropdb $NUEVA"
  exit 0
fi

printf '\n\033[1;32mCopias de Vitrina POS fuera del servidor (DigitalOcean Spaces)\033[0m\n\n'
read -rp "Nombre del bucket [vitrina-copias]: " B; B=${B:-vitrina-copias}
read -rp "Región del bucket [sfo3]: " R; R=${R:-sfo3}
read -rp "Access Key ID: " K
if [ "${1:-}" = "--ver" ]; then
  # Para escribirla a mano viéndola (celular sin pegar): al terminar se borra la pantalla.
  read -rp "Secret Key: " S; clear
else
  read -rsp "Secret Key (no se ve al escribirla): " S; echo
fi
# Se quitan espacios que a veces se cuelan al pegar.
K=$(printf '%s' "$K" | tr -d '[:space:]'); S=$(printf '%s' "$S" | tr -d '[:space:]')
[ -n "$K" ] && [ -n "$S" ] || { echo "Faltan las llaves (¿no se pegaron?). No se cambió nada. Para escribirlas viéndolas: vitrina-copias --ver"; exit 1; }
echo "Access Key ID de ${#K} caracteres y Secret Key de ${#S} caracteres (en Spaces suelen ser 20 y 43)."
for k in SPACES_BUCKET SPACES_REGION SPACES_KEY SPACES_SECRET; do sed -i "/^$k=/d" "$ENVF"; done
printf 'SPACES_BUCKET=%s\nSPACES_REGION=%s\nSPACES_KEY=%s\nSPACES_SECRET=%s\n' "$B" "$R" "$K" "$S" >> "$ENVF"
systemctl restart vitrina
printf 'Reiniciando el servidor'
for i in $(seq 1 60); do curl -fs http://127.0.0.1:8080/salud >/dev/null && break; printf '.'; sleep 2; done; echo
TOKEN=$(sed -n 's/^ADMIN_TOKEN=//p' "$ENVF")
RESP=$(curl -sS -w '\n%{http_code}' -X POST -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/admin/v1/copias/probar || true)
CODE=$(printf '%s' "$RESP" | tail -n1); BODY=$(printf '%s' "$RESP" | sed '$d')
echo "$BODY"
if [ "$CODE" = "200" ]; then
  echo
  curl -fsS -X POST -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/admin/v1/copias/ahora >/dev/null && echo "Haciendo la primera copia ahora (míralo en el panel → Copias)."
  printf '\n================================================================\n'
  printf ' Guarda esta LLAVE DE LAS COPIAS en un lugar seguro (administrador\n'
  printf ' de contraseñas). Sin ella no se pueden abrir las copias de Spaces\n'
  printf ' si este servidor se pierde. NO la compartas con nadie:\n\n'
  printf '   %s\n\n' "$(sed -n 's/^BACKUP_KEY=//p' "$ENVF")"
  printf ' Guarda también la MASTER_KEY (abre los certificados de facturación):\n\n'
  printf '   %s\n' "$(sed -n 's/^MASTER_KEY=//p' "$ENVF")"
  printf '================================================================\n'
else
  printf '\n\033[1;31mSpaces no aceptó las llaves.\033[0m\n'
  case "$BODY" in
    *SignatureDoesNotMatch*) echo "El Secret Key no es correcto: vuelve a pegarlo (o crea una llave nueva en Spaces → Access Keys).";;
    *InvalidAccessKeyId*) echo "El Access Key ID no es correcto.";;
    *AccessDenied*) echo "La llave no tiene permiso Read/Write/Delete sobre el bucket.";;
    *NoSuchBucket*) echo "No existe ese bucket en esa región: revisa el nombre y la región.";;
  esac
  echo "Vuelve a ejecutar vitrina-copias."
  exit 1
fi
COPIAS

# Vigía (2.7g; renovado tras el incidente del 11/12): cada minuto mira si el servidor responde. Con 3 fallas seguidas
# guarda un volcado de hilos (para saber por qué se trabó), avisa por correo (al correo guardado en el panel →
# Vigilancia), lo reinicia y avisa cuando vuelve. Un servidor caído no puede avisar de sí mismo.
# Este instalador lo vuelve a escribir cada vez que se ejecuta (también con vitrina-actualizar): así llega a los servidores
# que ya existen en su próxima actualización.
mkdir -p /var/lib/vitrina-vigia
install -d -o vitrina -g vitrina -m 750 "$DATOS/diagnostico"
poner_comando vitrina-vigia <<'VIGIA'
#!/usr/bin/env bash
# Vigía de Vitrina POS (lo pone el instalador). Las variables VIGIA_* solo las usan las pruebas.
ENVF=${VIGIA_ENVF:-/etc/vitrina/vitrina.env}
DATOS=${VIGIA_DATOS:-/var/lib/vitrina}
EST=${VIGIA_EST:-/var/lib/vitrina-vigia}
CANDADO=${VIGIA_CANDADO:-/run/vitrina-actualizar.lock}
URL=${VIGIA_URL:-http://127.0.0.1:8080/salud}
FALLAS=${VIGIA_FALLAS:-3}
MIN_ARRANQUE=${VIGIA_MIN_ARRANQUE:-120}
DIAG="$DATOS/diagnostico"
# Las fechas de los correos y de los archivos, en hora de República Dominicana (el Droplet está en UTC).
export TZ=America/Santo_Domingo
mkdir -p "$EST"
KEY=$(sed -n 's/^RESEND_API_KEY=//p' "$ENVF" 2>/dev/null)
FROM=$(sed -n 's/^MAIL_FROM=//p' "$ENVF" 2>/dev/null); FROM=${FROM:-Vitrina POS <no-responder@facturaprord.online>}
TO=$(tr -d '[:space:]' < "$DATOS/vigia.correo" 2>/dev/null)
fecha() { date -d "@$(( $1 / 1000 ))" '+%d/%m/%Y a las %H:%M'; }
# El texto va con \n (salto de línea en JSON); las comillas se escapan.
correo() {
  [ -n "$KEY" ] && [ -n "$TO" ] || return 0
  local asunto=${1//\"/\\\"} texto=${2//\"/\\\"}
  curl -fsS -m 20 https://api.resend.com/emails -H "Authorization: Bearer $KEY" -H 'Content-Type: application/json' \
    -d "$(printf '{"from":"%s","to":["%s"],"subject":"%s","text":"%s"}' "$FROM" "$TO" "$asunto" "$texto")" >/dev/null || true
}
# Volcado de hilos del servidor trabado, antes de reiniciarlo. Con jcmd si está instalado; si no (el servidor usa solo el
# JRE), kill -3 hace que Java escriba el volcado en su registro y de ahí se copia. Se quedan los 10 últimos.
volcado() {
  local pid=$1 f desde
  install -d -o vitrina -g vitrina -m 750 "$DIAG" 2>/dev/null || mkdir -p "$DIAG"
  f="$DIAG/vigia-$(date '+%Y-%m-%d_%H-%M-%S').txt"
  { echo "Volcado de hilos tomado por el vigía antes de reiniciar el servidor ($(date '+%d/%m/%Y %H:%M:%S'), hora de RD)"
    echo "Proceso: ${pid:-ninguno}"; echo; } > "$f"
  if [ "${pid:-0}" -gt 0 ] 2>/dev/null; then
    if command -v jcmd >/dev/null 2>&1 && timeout 20 runuser -u vitrina -- jcmd "$pid" Thread.print -l >> "$f" 2>&1; then
      :
    else
      desde=$(date '+%Y-%m-%d %H:%M:%S')
      echo "(Sin jcmd: volcado con kill -3, copiado del registro del servicio)" >> "$f"
      kill -3 "$pid" 2>/dev/null
      sleep "${VIGIA_ESPERA_VOLCADO:-3}"
      journalctl -u vitrina --since "$desde" -o cat --no-pager >> "$f" 2>&1
    fi
  else
    echo "El servicio no tenía un proceso en marcha." >> "$f"
  fi
  # También los volcados que dejó el vigía interno del servidor (los más nuevos explican mejor).
  ls -1t "$DIAG"/vigia-*.txt 2>/dev/null | tail -n +11 | xargs -r rm -f
  echo "$f"
}

# Se está actualizando o volviendo atrás (vitrina-actualizar y vitrina-revertir tienen este candado): no se revisa.
if ! flock -n "$CANDADO" true 2>/dev/null; then exit 0; fi
# El servicio está arrancando o apagándose: tampoco cuenta como falla.
case "$(systemctl is-active vitrina 2>/dev/null)" in activating|deactivating|reloading) exit 0;; esac
PID=$(systemctl show -p MainPID --value vitrina 2>/dev/null); PID=${PID:-0}
if [ "$PID" -gt 0 ] 2>/dev/null; then
  # Recién arrancado (menos de 2 minutos): puede estar abriendo sus bases.
  E=$(ps -o etimes= -p "$PID" 2>/dev/null | tr -d '[:space:]')
  if [ -n "$E" ] && [ "$E" -lt "$MIN_ARRANQUE" ]; then exit 0; fi
fi

if curl -fs -m 15 "$URL" >/dev/null; then
  if [ -f "$EST/avisado" ]; then
    DESDE=$(cat "$EST/caido" 2>/dev/null || date +%s%3N); AHORA=$(date +%s%3N)
    correo "Vitrina POS · El servidor volvió a funcionar" "El servidor no respondía desde el $(fecha "$DESDE") (hora de RD). Ya responde otra vez desde el $(fecha "$AHORA").$(cat "$EST/archivo" 2>/dev/null | sed 's/^/\\n\\nEl volcado de hilos de cuando estaba trabado quedó en: /')"
    TOKEN=$(sed -n 's/^ADMIN_TOKEN=//p' "$ENVF" 2>/dev/null)
    curl -fs -m 15 -X POST -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
      -d "{\"from\":$DESDE,\"to\":$AHORA}" "${URL%/salud}/admin/v1/vigilancia/caida" >/dev/null || true
  fi
  rm -f "$EST/fallas" "$EST/caido" "$EST/avisado" "$EST/archivo"
else
  N=$(( $(cat "$EST/fallas" 2>/dev/null || echo 0) + 1 )); echo "$N" > "$EST/fallas"
  [ -f "$EST/caido" ] || date +%s%3N > "$EST/caido"
  if [ "$N" -ge "$FALLAS" ] && [ ! -f "$EST/avisado" ]; then
    touch "$EST/avisado"
    ARCHIVO=$(volcado "$PID"); echo "$ARCHIVO" > "$EST/archivo"
    correo "Vitrina POS · El servidor no responde" "El servidor de Vitrina POS no responde desde el $(fecha "$(cat "$EST/caido")") (hora de RD). Se guardó un volcado de hilos en $ARCHIVO y se reinició solo.\n\nSi sigue así, entra al servidor y mira el motivo con: journalctl -u vitrina -n 100\nLos volcados (también los del vigía interno) están en $DIAG"
    systemctl restart vitrina || true
  elif [ -f "$EST/avisado" ] && [ $(( N % 10 )) -eq 0 ]; then
    # Sigue sin responder después de reiniciarlo: se intenta otra vez cada 10 minutos (sin otro correo).
    systemctl restart vitrina || true
  fi
fi
VIGIA
cat > /etc/systemd/system/vitrina-vigia.service <<'EOF'
[Unit]
Description=Vigía de Vitrina POS (avisa si el servidor no responde)

[Service]
Type=oneshot
ExecStart=/usr/local/bin/vitrina-vigia
TimeoutStartSec=150
EOF
cat > /etc/systemd/system/vitrina-vigia.timer <<'EOF'
[Unit]
Description=Revisa cada minuto que el servidor de Vitrina POS responda

[Timer]
OnBootSec=3min
OnUnitActiveSec=1min
AccuracySec=5s

[Install]
WantedBy=timers.target
EOF
systemctl daemon-reload
systemctl enable --now vitrina-vigia.timer >/dev/null

# Comando para que el servidor pueda enviar correos (alertas y códigos): "vitrina-correo" (pide la llave aquí, no en el chat).
poner_comando vitrina-correo <<'CORREO'
#!/usr/bin/env bash
set -euo pipefail
ENVF=/etc/vitrina/vitrina.env
[ "$(id -u)" = 0 ] || { echo "Ejecuta esto como root"; exit 1; }
printf '\n\033[1;32mCorreos de Vitrina POS (Resend)\033[0m\n\n'
echo "Crea una llave en resend.com → API Keys (y verifica tu dominio en Domains para enviar desde él)."
read -rsp "Llave de Resend (no se ve al escribirla): " K; echo
K=$(printf '%s' "$K" | tr -d '[:space:]')
[ -n "$K" ] || { echo "No se escribió la llave. No se cambió nada."; exit 1; }
ACTUAL=$(sed -n 's/^MAIL_FROM=//p' "$ENVF"); ACTUAL=${ACTUAL:-Vitrina POS <no-responder@facturaprord.online>}
read -rp "Remitente [$ACTUAL]: " F; F=${F:-$ACTUAL}
for k in RESEND_API_KEY MAIL_FROM; do sed -i "/^$k=/d" "$ENVF"; done
printf 'RESEND_API_KEY=%s\nMAIL_FROM=%s\n' "$K" "$F" >> "$ENVF"
systemctl restart vitrina
printf 'Reiniciando el servidor'
for i in $(seq 1 60); do curl -fs http://127.0.0.1:8080/salud >/dev/null && break; printf '.'; sleep 2; done; echo
TOKEN=$(sed -n 's/^ADMIN_TOKEN=//p' "$ENVF")
if curl -fsS -X POST -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{}' http://127.0.0.1:8080/admin/v1/vigilancia/prueba >/dev/null 2>&1; then
  echo "Listo: se envió un correo de prueba al correo de las alertas. Revisa tu bandeja (y la de spam)."
else
  echo "Llave guardada. Ahora abre el panel → Vigilancia, guarda tu correo y toca «Enviar una prueba»."
fi
CORREO

# Comando para las claves con que Vitrina POS cobra los planes: "vitrina-cobros azul|cardnet|paypal" (se piden aquí, no en el chat).
poner_comando vitrina-cobros <<'COBROS'
#!/usr/bin/env bash
set -euo pipefail
ENVF=/etc/vitrina/vitrina.env
[ "$(id -u)" = 0 ] || { echo "Ejecuta esto como root"; exit 1; }
QUITAR=0; if [ "${1:-}" = "quitar" ]; then QUITAR=1; shift; fi
P=${1:-}
case "$P" in
  azul) KEYS="AZUL_MERCHANT_ID AZUL_MERCHANT_NAME AZUL_AUTH_KEY AZUL_ENV" ;;
  cardnet) KEYS="CARDNET_MERCHANT_NUMBER CARDNET_TERMINAL CARDNET_MCC CARDNET_NAME CARDNET_ENV" ;;
  paypal) KEYS="PAYPAL_CLIENT_ID PAYPAL_SECRET PAYPAL_ENV" ;;
  *) echo "Uso: vitrina-cobros azul | cardnet | paypal   (o: vitrina-cobros quitar paypal)"; exit 1 ;;
esac
# Renovación automática con Azul (opcional): acceso a su API y certificado de cliente.
EXTRA="AZUL_AUTH1 AZUL_AUTH2 AZUL_CERT AZUL_CERT_CLAVE"
if [ "$QUITAR" = 1 ]; then
  for k in $KEYS; do sed -i "/^$k=/d" "$ENVF"; done
  if [ "$P" = azul ]; then for k in $EXTRA; do sed -i "/^$k=/d" "$ENVF"; done; rm -f /etc/vitrina/azul-cliente.p12; fi
  systemctl restart vitrina; echo "Claves de $P quitadas."; exit 0
fi
printf '\n\033[1;32mClaves de %s para cobrar los planes de Vitrina POS\033[0m\n' "$P"
echo "Son las de TU cuenta (Vitrina POS), no las de tus clientes. Lo secreto no se ve al escribirlo."
pedir() { read -rp "$1: " V; printf '%s' "$V" | tr -d '\r'; }
secreto() { read -rsp "$1 (no se ve): " V; echo >&2; printf '%s' "$V" | tr -d '[:space:]'; }
case "$P" in
  azul)
    A=$(pedir "Número de comercio (Merchant ID)"); B=$(pedir "Nombre del comercio [VITRINA POS]"); B=${B:-VITRINA POS}
    C=$(secreto "Auth Key"); D=$(pedir "Ambiente: TEST o REAL [TEST]"); D=${D:-TEST}
    VALS=("$A" "$B" "$C" "$D") ;;
  cardnet)
    A=$(pedir "Número de comercio"); B=$(pedir "Terminal"); C=$(pedir "Código de comercio MCC [7372]"); C=${C:-7372}
    D=$(pedir "Nombre del comercio [VITRINA POS]"); D=${D:-VITRINA POS}; E=$(pedir "Ambiente: TEST o REAL [TEST]"); E=${E:-TEST}
    VALS=("$A" "$B" "$C" "$D" "$E") ;;
  paypal)
    echo "En developer.paypal.com → Apps & Credentials, crea una app y copia el Client ID y el Secret."
    A=$(pedir "Client ID"); B=$(secreto "Secret"); C=$(pedir "Ambiente: sandbox o live [sandbox]"); C=${C:-sandbox}
    VALS=("$A" "$B" "$C") ;;
esac
for v in "${VALS[@]}"; do [ -n "$v" ] || { echo "Falta un dato. No se cambió nada."; exit 1; }; done
AUTO=0
if [ "$P" = azul ]; then
  echo
  echo "Renovación automática (opcional): para cobrar solo con la tarjeta guardada, Azul te da aparte el acceso a su API"
  echo "(Auth1 y Auth2) y un certificado de cliente. Si todavía no los tienes, deja esto en blanco (Enter): se sigue"
  echo "mandando el aviso con el enlace de pago, como hasta ahora."
  A1=$(secreto "Auth1 del API de Azul")
  if [ -n "$A1" ]; then
    A2=$(secreto "Auth2 del API de Azul"); [ -n "$A2" ] || { echo "Falta Auth2. No se cambió nada."; exit 1; }
    R=$(pedir "Ruta del certificado de Azul (.p12 o .pfx; o .crt/.pem con su llave .key)")
    [ -f "$R" ] || { echo "No existe ese archivo. No se cambió nada."; exit 1; }
    DEST=/etc/vitrina/azul-cliente.p12
    case "$R" in
      *.p12|*.pfx|*.P12|*.PFX)
        CL=$(secreto "Contraseña del certificado (Enter si no tiene)")
        CL="$CL" openssl pkcs12 -in "$R" -passin env:CL -noout 2>/dev/null || CL="$CL" openssl pkcs12 -legacy -in "$R" -passin env:CL -noout 2>/dev/null \
          || { echo "Esa contraseña no abre el certificado. No se cambió nada."; exit 1; }
        install -m 640 -o root -g vitrina "$R" "$DEST" ;;
      *)
        K=$(pedir "Ruta de la llave privada del certificado (.key)")
        [ -f "$K" ] || { echo "No existe ese archivo. No se cambió nada."; exit 1; }
        CL=$(openssl rand -hex 16)
        CL="$CL" openssl pkcs12 -export -in "$R" -inkey "$K" -out "$DEST.nuevo" -passout env:CL || { rm -f "$DEST.nuevo"; echo "No se pudo preparar el certificado. No se cambió nada."; exit 1; }
        install -m 640 -o root -g vitrina "$DEST.nuevo" "$DEST"; rm -f "$DEST.nuevo" ;;
    esac
    AUTO=1
  fi
fi
i=0; for k in $KEYS; do sed -i "/^$k=/d" "$ENVF"; printf '%s=%s\n' "$k" "${VALS[$i]}" >> "$ENVF"; i=$((i+1)); done
if [ "$AUTO" = 1 ]; then
  for k in $EXTRA; do sed -i "/^$k=/d" "$ENVF"; done
  printf 'AZUL_AUTH1=%s\nAZUL_AUTH2=%s\nAZUL_CERT=%s\nAZUL_CERT_CLAVE=%s\n' "$A1" "$A2" "$DEST" "$CL" >> "$ENVF"
fi
systemctl restart vitrina
printf 'Reiniciando el servidor'
for i in $(seq 1 60); do curl -fs http://127.0.0.1:8080/salud >/dev/null && break; printf '.'; sleep 2; done; echo
echo "Listo: claves de $P guardadas. En el panel → Cobros verás «Claves puestas» y ahí lo enciendes."
[ "$AUTO" = 1 ] && echo "Renovación automática con Azul: acceso al API y certificado guardados (no se muestran)."
exit 0
COBROS

# Código del panel (maqueta S7): "vitrina-panel-2fa" enciende la verificación en dos pasos del panel administrativo. Sale un
# QR en la pantalla del servidor, se escanea con la app de códigos y se confirma con un código: nunca pasa por el chat.
# "vitrina-panel-2fa apagar" la apaga (el panel vuelve a entrar solo con su clave).
poner_comando vitrina-panel-2fa <<'PANEL2FA'
#!/usr/bin/env bash
set -euo pipefail
ENVF=/etc/vitrina/vitrina.env
[ "$(id -u)" = 0 ] || { echo "Ejecuta esto como root"; exit 1; }
verde() { printf '\n\033[1;32m%s\033[0m\n' "$*"; }
rojo() { printf '\n\033[1;31m%s\033[0m\n' "$*"; }
reiniciar() {
  systemctl restart vitrina
  printf 'Reiniciando el servidor'
  for i in $(seq 1 60); do curl -fs http://127.0.0.1:8080/salud >/dev/null && break; printf '.'; sleep 2; done; echo
}
# El archivo de claves tiene que terminar en salto de línea: si no, la clave nueva queda pegada a la última línea y el
# servidor no la ve. Además se quita un PANEL_TOTP que haya quedado pegado así antes (arregla también la línea de antes).
preparar_archivo() {
  sed -i 's/\(.\)PANEL_TOTP=[A-Z2-7]*$/\1/' "$ENVF"
  [ -z "$(tail -c 1 "$ENVF")" ] || echo >> "$ENVF"
}
# Lo que dice el servidor de verdad (el mismo dato que usa la pantalla de entrada del panel).
encendido_en_servidor() { curl -fs http://127.0.0.1:8080/admin/v1/entrar 2>/dev/null | grep -q '"twoFactor":true'; }
# El código de 6 números de un paso de 30 segundos (RFC 6238, como Google Authenticator): solo con openssl y coreutils.
totp() {
  local key msg mac off n
  key=$(printf '%s' "$1" | base32 -d 2>/dev/null | od -An -v -tx1 | tr -d ' \n')
  msg=$(printf '%016x' "$2" | sed 's/../\\x&/g')
  mac=$(printf "$msg" | openssl dgst -sha1 -mac HMAC -macopt "hexkey:$key" | awk '{print $NF}')
  off=$(( 16#${mac:39:1} ))
  n=$(( 16#${mac:$((off * 2)):8} & 0x7fffffff ))
  printf '%06d' $(( n % 1000000 ))
}
if [ "${1:-}" = "apagar" ]; then
  grep -q '^PANEL_TOTP=' "$ENVF" || { echo "El código del panel ya está apagado."; exit 0; }
  read -rp "¿Apagar el código del panel? Para entrar bastará la clave del panel. Escribe SI para seguir: " R
  [ "$R" = "SI" ] || { echo "No se cambió nada."; exit 1; }
  rm -f /etc/vitrina/panel-2fa-pendiente
  preparar_archivo
  sed -i '/^PANEL_TOTP=/d' "$ENVF"
  reiniciar
  if encendido_en_servidor; then rojo "El servidor todavía pide el código. Revisa con:  systemctl status vitrina"; exit 1; fi
  echo "Listo: el código del panel quedó apagado. Lo vuelves a encender con:  vitrina-panel-2fa"
  exit 0
fi
[ -z "${1:-}" ] || { echo "Uso: vitrina-panel-2fa   (o: vitrina-panel-2fa apagar)"; exit 1; }
verde "Código del panel de Vitrina POS (verificación en dos pasos)"
echo "Después de esto, para entrar al panel harán falta la clave del panel y el código de tu app de códigos"
echo "(Google Authenticator, Microsoft Authenticator…). Las sesiones abiertas del panel se cierran."
# Si la ventana se cerró a mitad (la consola del navegador del celular se recarga al cambiar a la app de códigos), la
# clave del QR que ya se escaneó queda guardada 30 minutos, solo para root: al volver a ejecutar esto, se sigue con la misma.
PEND=/etc/vitrina/panel-2fa-pendiente
SECRETO=""
if [ -f "$PEND" ] && [ $(( $(date +%s) - $(stat -c %Y "$PEND") )) -lt 1800 ]; then
  SECRETO=$(tr -cd 'A-Z2-7' < "$PEND")
  [ "${#SECRETO}" -ge 16 ] || SECRETO=""
fi
[ -n "$SECRETO" ] || rm -f "$PEND"
if [ -z "$SECRETO" ] && grep -q '^PANEL_TOTP=' "$ENVF"; then
  echo
  echo "Ya está encendido. Si sigues, el código de antes deja de servir (por ejemplo, si cambiaste de celular)."
  read -rp "¿Seguir? Escribe SI: " R
  [ "$R" = "SI" ] || { echo "No se cambió nada."; exit 1; }
fi
command -v qrencode >/dev/null || apt-get install -y -q qrencode >/dev/null 2>&1 || true
if [ -n "$SECRETO" ]; then
  echo
  verde "Sigues donde quedaste: es el mismo QR de hace un rato."
  echo "Si ya lo escaneaste, NO lo escanees otra vez: abre la app, busca «Vitrina POS» y pasa al paso 2."
  echo "Si no llegaste a escanearlo, escanéalo ahora."
else
  SECRETO=$(head -c 20 /dev/urandom | base32 | tr -d '=\n')
  (umask 077; printf '%s\n' "$SECRETO" > "$PEND")
fi
URI="otpauth://totp/Vitrina%20POS:Panel%20de%20Vitrina?secret=$SECRETO&issuer=Vitrina%20POS&algorithm=SHA1&digits=6&period=30"
echo
echo "1. Abre tu app de códigos en el celular, toca «+» y escanea este QR:"
echo "   (Si esta ventana se cierra o se recarga al cambiar de app, no pasa nada: vuelve a entrar y ejecuta otra vez"
echo "   vitrina-panel-2fa. Sigue con este mismo QR durante 30 minutos.)"
echo
if command -v qrencode >/dev/null; then qrencode -t ANSIUTF8 "$URI"; else echo "   (no se pudo mostrar el QR: falta el programa qrencode)"; fi
echo "   Si no puedes escanearlo, elige «Ingresar clave» y escribe esta clave (tipo: basada en el tiempo):"
printf '   \033[1m%s\033[0m\n' "$(printf '%s' "$SECRETO" | sed 's/..../& /g; s/ $//')"
echo
OK=0
for intento in 1 2 3; do
  read -rp "2. Escribe los 6 números que te muestra la app ahora: " C
  C=$(printf '%s' "$C" | tr -cd '0-9')
  AHORA=$(( $(date +%s) / 30 ))
  for paso in $((AHORA - 1)) "$AHORA" $((AHORA + 1)); do
    if [ "${#C}" = 6 ] && [ "$(totp "$SECRETO" "$paso")" = "$C" ]; then OK=1; break; fi
  done
  [ "$OK" = 1 ] && break
  echo "Ese código no coincide. Revisa que la hora del celular esté en automático y escribe el que sale ahora."
done
[ "$OK" = 1 ] || { rojo "No se pudo confirmar el código. No se cambió nada: vuelve a ejecutar vitrina-panel-2fa (sigue con el mismo QR)."; exit 1; }
rm -f "$PEND"
preparar_archivo
sed -i '/^PANEL_TOTP=/d' "$ENVF"
printf 'PANEL_TOTP=%s\n' "$SECRETO" >> "$ENVF"
SECRETO=""; URI=""
reiniciar
if ! encendido_en_servidor; then
  rojo "La clave se guardó, pero el servidor todavía no pide el código."
  echo "Espera un minuto y vuelve a ejecutar vitrina-panel-2fa. Si sigue igual, revisa el servidor con:  systemctl status vitrina"
  exit 1
fi
verde "Listo: el código del panel quedó encendido (el servidor ya lo pide)."
echo "Desde ahora, al entrar al panel escribe la clave del panel y el código de tu app."
echo "Si pierdes el celular, entra aquí al servidor y ejecuta otra vez vitrina-panel-2fa con el celular nuevo."
PANEL2FA

# Llave de la firma de las actualizaciones de las apps (S6): "vitrina-llave-apps" crea una pareja de llaves y la muestra UNA
# vez para copiarla a GitHub (la secreta como secreto VITRINA_FIRMA_APPS del ambiente "publicar"; la pública como
# variable VITRINA_FIRMA_APPS_PUB). En el servidor no queda nada guardado. Desde la versión que se compile con la llave
# pública, las apps de Windows y Mac solo instalan actualizaciones firmadas con ella.
poner_comando vitrina-llave-apps <<'LLAVEAPPS'
#!/usr/bin/env bash
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "Ejecuta esto como root"; exit 1; }
verde() { printf '\n\033[1;32m%s\033[0m\n' "$*"; }
verde "Llave de la firma de las actualizaciones de Vitrina POS"
echo "Crea la llave con la que GitHub firma cada actualización de las apps. Las apps nuevas solo instalan"
echo "actualizaciones con esa firma: aunque alguien cambie un instalador en GitHub, la app no lo acepta."
echo
echo "Antes de seguir, ten abierto GitHub en la computadora (Settings del repositorio). Esto se hace UNA sola vez:"
echo "si la vuelves a crear, las apps que ya tienen la llave de antes no se actualizan solas (hay que bajarlas de la página)."
read -rp "¿Crear la llave? Escribe SI: " R
[ "$R" = "SI" ] || { echo "No se creó nada."; exit 1; }
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
chmod 700 "$T"
openssl ecparam -name prime256v1 -genkey -noout | openssl pkcs8 -topk8 -nocrypt -outform PEM > "$T/k.pem"
SECRETA=$(base64 -w0 "$T/k.pem")
PUBLICA=$(openssl ec -in "$T/k.pem" -pubout -outform DER 2>/dev/null | base64 -w0)
rm -f "$T/k.pem"
echo
echo "1. En GitHub: Settings → Environments → «publicar» (si no está, New environment y ponle publicar)."
echo "   En «Deployment branches and tags» elige «Selected branches and tags» y agrega la rama:"
echo "   claude/android-product-catalog-app-oef20t"
echo
echo "2. En ese mismo ambiente «publicar» → Add environment secret. Nombre: VITRINA_FIRMA_APPS. Valor (todo en una línea):"
echo
printf '\033[1m%s\033[0m\n' "$SECRETA"
echo
echo "   Es la llave SECRETA: va solo en GitHub. Guarda también una copia en tu administrador de contraseñas."
echo "   No la mandes por chat, correo ni WhatsApp."
echo
echo "3. Settings → Secrets and variables → Actions → pestaña Variables → New repository variable."
echo "   Nombre: VITRINA_FIRMA_APPS_PUB. Valor (esta es la pública, no es secreta):"
echo
printf '\033[1m%s\033[0m\n' "$PUBLICA"
SECRETA=""; PUBLICA=""
echo
read -rp "Cuando termines de copiar las dos, pulsa Enter para borrar la pantalla. " _ || true
clear 2>/dev/null || printf '\033c'
verde "Listo. En el servidor no quedó guardada ninguna llave."
echo "La próxima versión que se publique lleva la llave pública y queda firmada."
LLAVEAPPS

# Desde dónde se puede usar el panel: "vitrina-panel-ips 1.2.3.4,5.6.7.8" (o un rango 200.88.1.0/24); "vitrina-panel-ips todos"
# lo deja abrir desde cualquier lugar. Los comandos del mismo servidor siempre pueden.
poner_comando vitrina-panel-ips <<'PANELIPS'
#!/usr/bin/env bash
set -euo pipefail
ENVF=/etc/vitrina/vitrina.env
[ "$(id -u)" = 0 ] || { echo "Ejecuta esto como root"; exit 1; }
reiniciar() {
  systemctl restart vitrina
  printf 'Reiniciando el servidor'
  for i in $(seq 1 60); do curl -fs http://127.0.0.1:8080/salud >/dev/null && break; printf '.'; sleep 2; done; echo
}
ACTUAL=$(sed -n 's/^PANEL_IPS=//p' "$ENVF")
SSH_IP=${SSH_CLIENT:-}; SSH_IP=${SSH_IP%% *}
if [ -z "${1:-}" ]; then
  echo "El panel se puede usar desde: ${ACTUAL:-cualquier lugar}"
  echo
  echo "Uso:  vitrina-panel-ips 1.2.3.4            solo desde esa dirección"
  echo "      vitrina-panel-ips 1.2.3.4,5.6.7.8    desde varias (o un rango: 200.88.1.0/24)"
  echo "      vitrina-panel-ips todos              desde cualquier lugar"
  echo
  echo "Tu dirección la ves en el panel → Seguridad → limitar.${SSH_IP:+ Esta conexión al servidor viene de: $SSH_IP}"
  exit 0
fi
if [ "$1" = "todos" ]; then
  sed -i '/^PANEL_IPS=/d' "$ENVF"
  reiniciar
  echo "Listo: el panel se puede usar desde cualquier lugar."
  exit 0
fi
LISTA=$(printf '%s' "$*" | tr ' ;' ',,' | tr -s ',' | sed 's/^,//; s/,$//')
IFS=',' read -ra PARTES <<< "$LISTA"
for p in "${PARTES[@]}"; do
  if ! [[ "$p" =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}(/[0-9]{1,2})?$ || "$p" =~ ^[0-9A-Fa-f:]+(/[0-9]{1,3})?$ ]]; then
    echo "«$p» no es una dirección de internet (ejemplo: 190.80.12.34). No se cambió nada."; exit 1
  fi
done
sed -i '/^PANEL_IPS=/d' "$ENVF"
[ -z "$(tail -c 1 "$ENVF")" ] || echo >> "$ENVF"
printf 'PANEL_IPS=%s\n' "$LISTA" >> "$ENVF"
reiniciar
echo "Listo: el panel solo abre desde: $LISTA"
echo "Si tu internet cambia de dirección y el panel dice «No disponible», entra aquí al servidor y vuelve a ejecutar este"
echo "comando con la dirección nueva (o «vitrina-panel-ips todos»)."
PANELIPS

paso "7/8 Copia de la base central antes de actualizar"
# Sin copia no se actualiza: si la versión nueva cambia la base y sale mal, esta copia permite volver atrás.
mkdir -p "$COPIAS_BASE"
chmod 700 "$COPIAS_BASE"
DUMP="$COPIAS_BASE/vitrina-$(date +%Y%m%d-%H%M%S).dump"
# La redirección la hace root a propósito: PostgreSQL no puede escribir en la carpeta de las copias.
# shellcheck disable=SC2024
if sudo -u postgres pg_dump -Fc vitrina > "$DUMP.parcial" && [ -s "$DUMP.parcial" ] && pg_restore -l "$DUMP.parcial" >/dev/null 2>&1; then
  mv "$DUMP.parcial" "$DUMP"
  chmod 600 "$DUMP"
  echo "Copia guardada: $DUMP"
else
  rm -f "$DUMP.parcial"
  falla "No se pudo copiar la base central. No se cambió el servidor (sigue la versión de antes)."
  exit 1
fi
# Se quedan las 5 copias más recientes.
find "$COPIAS_BASE" -maxdepth 1 -name 'vitrina-*.dump' | sort -r | tail -n +6 | xargs -r rm -f
ESQ_ANTES=$(version_esquema)

paso "8/8 Cambio de versión del servidor (arranca solo al prender el servidor)"
mkdir -p "$VERS"
rm -rf "$APP/nuevo" "$VERS"/*.parcial
T=$(date +%Y%m%d-%H%M%S)
# Las instalaciones anteriores a este arreglo tienen "actual" y "anterior" como carpetas: pasan a versiones/.
for n in anterior actual; do
  if [ -d "$APP/$n" ] && [ ! -L "$APP/$n" ]; then
    mv "$APP/$n" "$VERS/previa-$T-$n"
    enlazar "$n" "$VERS/previa-$T-$n"
  fi
done
ACT=$(destino actual)
ANT=$(destino anterior)
if [ -n "$ACT" ] && [ "$(cat "$ACT/.vitrina-sha256" 2>/dev/null || true)" = "$SUMA" ]; then
  # Ya está instalada esta misma versión: no se toca "anterior" (así ejecutarlo dos veces no pierde la versión buena).
  MISMA=1
  NUEVA=$ACT
  echo "Esta versión del servidor ya está instalada; solo se reinicia."
else
  MISMA=0
  NUEVA="$VERS/$T-${SUMA:0:12}"
  mkdir -p "$NUEVA.parcial"
  tar -xf "$TMP/vitrina-server.tar" -C "$NUEVA.parcial"
  mv "$NUEVA.parcial/vitrina-server" "$NUEVA"
  rm -rf "$NUEVA.parcial"
  echo "$SUMA" > "$NUEVA/.vitrina-sha256"
fi

# Memoria para Java: el 45 % del Droplet (mínimo 512 MB); el resto es para PostgreSQL, las bases de los negocios y el sistema.
# Si se acaba, el servicio se reinicia solo en vez de quedarse trabado. Tope del servicio entero: el 80 % (así el sistema
# no mata a PostgreSQL por falta de memoria).
MEM_MB=$(awk '/MemTotal/ {print int($2/1024)}' /proc/meminfo)
XMX=$(( MEM_MB * 45 / 100 )); [ "$XMX" -lt 512 ] && XMX=512
MEMMAX=$(( MEM_MB * 80 / 100 )); [ "$MEMMAX" -lt $(( XMX + 256 )) ] && MEMMAX=$(( XMX + 256 ))
cat > /etc/systemd/system/vitrina.service <<EOF
[Unit]
Description=Servidor de Vitrina POS
After=network-online.target postgresql.service
Wants=network-online.target
Requires=postgresql.service

[Service]
User=vitrina
EnvironmentFile=$ENVF
Environment="JAVA_OPTS=-Xmx${XMX}m -XX:+ExitOnOutOfMemoryError"
ExecStart=$APP/actual/bin/vitrina-server
MemoryMax=${MEMMAX}M
# El servidor se apaga solo en menos de ~22 s (incidente del 11/12: antes podía quedarse trabado y systemd esperaba 90 s).
TimeoutStopSec=30
Restart=always
RestartSec=5
NoNewPrivileges=true
ProtectSystem=strict
ProtectHome=true
ReadWritePaths=$DATOS
PrivateTmp=true

[Install]
WantedBy=multi-user.target
EOF
systemctl daemon-reload
systemctl enable vitrina >/dev/null
# El vigía se pausa mientras se cambia de versión; "limpiar" lo vuelve a encender al terminar.
systemctl stop vitrina-vigia.timer >/dev/null 2>&1 || true
if [ "$MISMA" = 0 ]; then
  # La versión que estaba pasa a ser "anterior"; la que era "anterior" se queda en disco hasta que la nueva funcione.
  if [ -n "$ACT" ]; then enlazar anterior "$ACT"; fi
  enlazar actual "$NUEVA"
fi
systemctl restart vitrina

if esperar_salud; then
  # La nueva funciona: se borran las versiones viejas (se quedan solo "actual" y "anterior").
  ACT2=$(destino actual); ANT2=$(destino anterior)
  for d in "$VERS"/*; do
    [ -d "$d" ] || continue
    if [ "$d" != "$ACT2" ] && [ "$d" != "$ANT2" ]; then rm -rf "$d"; fi
  done
  curl -fs http://127.0.0.1:8080/salud || true
  echo
  printf '\n\033[1;32mListo: el servidor de Vitrina POS está funcionando.\033[0m\n'
  if [ -n "$ANT2" ]; then echo "Si notas algo raro con esta versión, vuelve a la anterior con:  vitrina-revertir"; fi
elif [ "$MISMA" = 0 ] && [ -n "$ACT" ]; then
  falla "La versión nueva no respondió en 2 minutos. Volviendo sola a la versión anterior…"
  systemctl stop vitrina
  ESQ_DESPUES=$(version_esquema)
  enlazar actual "$ACT"
  if [ -n "$ANT" ]; then enlazar anterior "$ANT"; else rm -f "$APP/anterior"; fi
  touch "$NUEVA/.fallida"
  # Las migraciones de la base central se aplican al arrancar, todas juntas o ninguna (una sola transacción).
  # Si la versión nueva no llegó a cambiar la base, basta con volver al programa anterior y no se pierde nada.
  # Si sí la cambió, se devuelve la base a la copia de hace un momento (el servidor nuevo no llegó a responder,
  # así que no recibió trabajo de los negocios). La base cambiada no se borra: queda como vitrina_antes_FECHA.
  # Ojo: los datos de cada negocio (archivos .db) no se devuelven; tienen sus propias copias de la noche.
  if [ "$ESQ_DESPUES" != "$ESQ_ANTES" ]; then
    echo "La versión nueva cambió la base central (migración $ESQ_ANTES → ${ESQ_DESPUES:-?}). Se devuelve a la copia de antes."
    VITRINA_EN_ACTUALIZACION=1 /usr/local/bin/vitrina-revertir --base "$DUMP" --si \
      || falla "No se pudo devolver la base sola. Hazlo con:  vitrina-revertir --base $DUMP"
  fi
  systemctl restart vitrina
  if esperar_salud; then
    printf '\n\033[1;33mEl servidor volvió a la versión anterior y funciona. La versión nueva no se instaló.\033[0m\n'
  else
    falla "Tampoco responde la versión anterior. Mira el motivo con: journalctl -u vitrina -n 50"
  fi
  echo "La copia de la base de antes de actualizar quedó en: $DUMP"
  echo "Para ver el motivo del fallo de la versión nueva: journalctl -u vitrina -n 100"
  exit 1
else
  falla "El servidor no arrancó. Mira el motivo con: journalctl -u vitrina -n 50"
  if [ -n "$ANT" ]; then echo "Para volver a la versión anterior:  vitrina-revertir"; fi
  echo "La copia de la base de antes de actualizar quedó en: $DUMP"
  exit 1
fi
if [ "$NUEVO" = 1 ]; then
  cat <<EOF

================================================================
 Clave del panel administrativo (guárdala en un lugar seguro,
 NO la compartas con nadie; sirve para manejar planes y pagos):

   $(sed -n 's/^ADMIN_TOKEN=//p' "$ENVF")

 Siempre la puedes volver a ver con:  grep ADMIN_TOKEN $ENVF

 Para que el panel pida también un código de tu celular
 (recomendado):  vitrina-panel-2fa
================================================================
EOF
fi
echo "Cuando el dominio apunte aquí, abre https://$DOMINIO/salud en el navegador."
}

principal "$@" </dev/null
# FIN DEL INSTALADOR DE VITRINA POS
