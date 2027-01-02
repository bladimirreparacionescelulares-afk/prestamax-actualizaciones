-- WhatsApp automático (Meta WhatsApp Cloud API): cada mensaje que la nube mandó por el número del negocio. Sin el texto del
-- mensaje ni el teléfono completo (solo los últimos 4 números, para reconocerlo): la plantilla, quién lo pidió, el fiado (si
-- es de un fiado) y cómo va (enviado, entregado, leído, no llegó). wamid: el número que le da Meta (con él llegan los avisos).
-- Sirve para "Este mes: N mensajes" y su costo aproximado. Se guardan unos 13 meses.
CREATE TABLE IF NOT EXISTS whatsapp_envio (
  id BIGSERIAL PRIMARY KEY,
  negocio_id BIGINT NOT NULL,
  wamid TEXT,
  plantilla TEXT NOT NULL,
  para TEXT NOT NULL DEFAULT '',
  fiado_id BIGINT,
  quien TEXT NOT NULL DEFAULT '',
  estado TEXT NOT NULL,
  detalle TEXT NOT NULL DEFAULT '',
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  cambiado TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS whatsapp_envio_wamid ON whatsapp_envio (wamid) WHERE wamid IS NOT NULL;
CREATE INDEX IF NOT EXISTS whatsapp_envio_mes ON whatsapp_envio (negocio_id, creado);
