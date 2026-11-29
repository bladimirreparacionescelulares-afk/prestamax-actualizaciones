#!/usr/bin/env bash
# Instalador del servidor de Vitrina POS en un Droplet con Ubuntu 24.04.
# Se pega en la consola del Droplet (como root):
#   curl -fsSL <dirección de este archivo> | bash
# Se puede volver a ejecutar: actualiza el servidor y conserva las llaves y los datos.
set -euo pipefail

DOMINIO="${DOMINIO:-api.facturaprord.online}"
REPO="bladimirreparacionescelulares-afk/prestamax-actualizaciones"
DESCARGA="https://github.com/$REPO/releases/download/vitrina-servidor"
ENVF=/etc/vitrina/vitrina.env
DATOS=/var/lib/vitrina
APP=/opt/vitrina

paso() { printf '\n\033[1;32m==> %s\033[0m\n' "$*"; }
[ "$(id -u)" = 0 ] || { echo "Ejecuta esto como root"; exit 1; }
export DEBIAN_FRONTEND=noninteractive

paso "1/7 Programas del sistema (Java, PostgreSQL, Caddy, cortafuegos)"
apt-get update -q
apt-get install -y -q openjdk-17-jre-headless postgresql caddy ufw fail2ban curl openssl unattended-upgrades
systemctl enable --now postgresql fail2ban

paso "2/7 Memoria de apoyo (swap de 2 GB)"
if ! swapon --show | grep -q /swapfile; then
  fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
  grep -q /swapfile /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

paso "3/7 Cortafuegos: solo SSH, HTTP y HTTPS"
ufw allow OpenSSH >/dev/null
ufw allow 80/tcp >/dev/null
ufw allow 443/tcp >/dev/null
ufw --force enable >/dev/null

paso "4/7 Llaves y base de datos (se crean aquí y no salen del servidor)"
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
chown root:vitrina "$ENVF"
chmod 640 "$ENVF"
DBPASS=$(sed -n 's/^DB_PASSWORD=//p' "$ENVF")
if ! sudo -u postgres psql -tAc "SELECT 1 FROM pg_roles WHERE rolname='vitrina'" | grep -q 1; then
  sudo -u postgres psql -qc "CREATE ROLE vitrina LOGIN PASSWORD '$DBPASS'"
fi
if ! sudo -u postgres psql -tAc "SELECT 1 FROM pg_database WHERE datname='vitrina'" | grep -q 1; then
  sudo -u postgres createdb -O vitrina vitrina
fi

paso "5/7 Descargando el servidor de Vitrina POS"
TMP=$(mktemp -d)
curl -fsSL -o "$TMP/vitrina-server.tar" "$DESCARGA/vitrina-server.tar"
curl -fsSL -o "$TMP/vitrina-server.tar.sha256" "$DESCARGA/vitrina-server.tar.sha256"
echo "$(cat "$TMP/vitrina-server.tar.sha256")  $TMP/vitrina-server.tar" | sha256sum -c --quiet
rm -rf "$APP/nuevo" && mkdir -p "$APP/nuevo"
tar -xf "$TMP/vitrina-server.tar" -C "$APP/nuevo"
rm -rf "$APP/anterior"
[ -d "$APP/actual" ] && mv "$APP/actual" "$APP/anterior"
mv "$APP/nuevo/vitrina-server" "$APP/actual"
rm -rf "$APP/nuevo" "$TMP"

paso "6/7 Servicio (arranca solo al prender el servidor)"
# Memoria para Java: el 60 % del Droplet (mínimo 512 MB). Si se acaba, el servicio se reinicia solo en vez de quedarse trabado.
MEM_MB=$(awk '/MemTotal/ {print int($2/1024)}' /proc/meminfo)
XMX=$(( MEM_MB * 60 / 100 )); [ "$XMX" -lt 512 ] && XMX=512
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
systemctl restart vitrina

paso "7/7 HTTPS con candado para $DOMINIO"
cat > /etc/caddy/Caddyfile <<EOF
$DOMINIO {
    encode gzip
    reverse_proxy 127.0.0.1:8080
}
EOF
systemctl enable caddy >/dev/null
systemctl restart caddy

# Comando para actualizar después: "vitrina-actualizar"
cat > /usr/local/bin/vitrina-actualizar <<EOF
#!/usr/bin/env bash
curl -fsSL https://raw.githubusercontent.com/$REPO/claude/android-product-catalog-app-oef20t/vitrina-pos/server/instalar.sh | bash
EOF
chmod +x /usr/local/bin/vitrina-actualizar

# Comando para configurar las copias fuera del servidor: "vitrina-copias" (pide las llaves de Spaces aquí, no en el chat).
cat > /usr/local/bin/vitrina-copias <<'COPIAS'
#!/usr/bin/env bash
set -euo pipefail
ENVF=/etc/vitrina/vitrina.env
[ "$(id -u)" = 0 ] || { echo "Ejecuta esto como root"; exit 1; }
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
chmod +x /usr/local/bin/vitrina-copias

printf 'Esperando a que arranque'
for i in $(seq 1 60); do
  if curl -fs http://127.0.0.1:8080/salud >/dev/null; then break; fi
  printf '.'; sleep 2
done
echo
if curl -fs http://127.0.0.1:8080/salud; then
  echo
  printf '\n\033[1;32mListo: el servidor de Vitrina POS está funcionando.\033[0m\n'
else
  printf '\n\033[1;31mEl servidor no arrancó. Mira el motivo con: journalctl -u vitrina -n 50\033[0m\n'
  exit 1
fi
if [ "$NUEVO" = 1 ]; then
  cat <<EOF

================================================================
 Clave del panel administrativo (guárdala en un lugar seguro,
 NO la compartas con nadie; sirve para manejar planes y pagos):

   $(sed -n 's/^ADMIN_TOKEN=//p' "$ENVF")

 Siempre la puedes volver a ver con:  grep ADMIN_TOKEN $ENVF
================================================================
EOF
fi
echo "Cuando el dominio apunte aquí, abre https://$DOMINIO/salud en el navegador."
