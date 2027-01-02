#!/bin/bash
# Vitrina POS: termina la actualización en la Mac y vuelve a abrir la app.
# La arranca la app con las variables VITRINA_*:
#   VITRINA_PID  la app que se está cerrando      VITRINA_DMG  la imagen bajada
#   VITRINA_APP  la app instalada (…/Vitrina POS.app)  VITRINA_NEW  la versión nueva (ej. 1.113.0)
#   VITRINA_RES  dónde se anota el resultado      VITRINA_LOG  registro de lo que pasó
#   VITRINA_MODO "reemplazar": la cambia sola por la nueva; "esperar": la persona la arrastra y al terminar se abre.
# Resultado: 0 = instalada; 2 = no se pudo copiar; 3 = la imagen no trae la app; 4 = no se pudo abrir la imagen.
exec >>"${VITRINA_LOG:-/dev/null}" 2>&1
echo "=== $(date) modo=$VITRINA_MODO versión=$VITRINA_NEW"
APP="$VITRINA_APP"
RES="$VITRINA_RES"
abrir() { [ "$VITRINA_NO_ABRIR" = "1" ] || open "$1"; }
version() { /usr/libexec/PlistBuddy -c "Print :CFBundleShortVersionString" "$1/Contents/Info.plist" 2>/dev/null; }

# 1) Espera a que la app se cierre (hasta 90 s).
if [ -n "$VITRINA_PID" ]; then
  for i in $(seq 1 90); do kill -0 "$VITRINA_PID" 2>/dev/null || break; sleep 1; done
fi

if [ "$VITRINA_MODO" = "esperar" ]; then
  # La persona arrastra la app nueva a Aplicaciones: hasta 30 minutos para que quede copiada entera, y se abre.
  for i in $(seq 1 900); do
    for c in "$APP" "/Applications/Vitrina POS.app"; do
      if [ -n "$c" ] && [ "$(version "$c")" = "$VITRINA_NEW" ]; then
        a=""
        for k in $(seq 1 30); do b=$(du -sk "$c" 2>/dev/null | cut -f1); [ -n "$b" ] && [ "$a" = "$b" ] && break; a=$b; sleep 2; done
        echo 0 > "$RES"
        echo "resultado 0 ($c)"
        abrir "$c"
        exit 0
      fi
    done
    sleep 2
  done
  echo "no se pasó la app nueva en 30 minutos"
  exit 0
fi

# 2) Reemplazar sola: se monta la imagen sin mostrarla, se copia la app nueva al lado y se cambia por la de antes.
MNT=$(mktemp -d /tmp/vitrina-act-XXXXXX)
CODE=4
if hdiutil attach -nobrowse -noautoopen -readonly -mountpoint "$MNT" "$VITRINA_DMG"; then
  CODE=3
  SRC=$(find "$MNT" -maxdepth 1 -name "*.app" -print -quit)
  if [ -n "$SRC" ]; then
    NUEVA="$APP.nueva"
    VIEJA="$APP.vieja"
    rm -rf "$NUEVA" "$VIEJA"
    CODE=2
    if ditto "$SRC" "$NUEVA"; then
      if mv "$APP" "$VIEJA" && mv "$NUEVA" "$APP"; then
        rm -rf "$VIEJA"
        touch "$APP"
        CODE=0
      else
        [ -e "$APP" ] || mv "$VIEJA" "$APP"
        rm -rf "$NUEVA"
      fi
    else
      rm -rf "$NUEVA"
    fi
  fi
  hdiutil detach "$MNT" -quiet || hdiutil detach "$MNT" -force -quiet
fi
rmdir "$MNT" 2>/dev/null
echo "$CODE" > "$RES"
echo "resultado $CODE"
# La nueva, o la de antes si no se pudo.
abrir "$APP"
