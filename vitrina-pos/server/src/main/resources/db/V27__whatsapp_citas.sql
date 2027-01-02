-- Masajes: los recordatorios de las citas por WhatsApp automático. Una fila por cita, por tipo (antes = un día antes, dia = el
-- mismo día, agendada = al agendar) y por hora de la cita (inicio, en milisegundos): se anota ANTES de mandarlo, así sale una
-- sola vez aunque el servidor se reinicie o dos revisiones se crucen; si la cita se mueve a otra hora, le vuelve a tocar.
-- wamid: el número que le dio Meta (con él se sabe si se entregó o se leyó, en whatsapp_envio, y a qué cita responde el
-- cliente). estado: pendiente, enviado, fila (Meta ocupado: se reintenta) o error (con su detalle). Sin el texto ni el teléfono.
CREATE TABLE IF NOT EXISTS whatsapp_cita (
  id BIGSERIAL PRIMARY KEY,
  negocio_id BIGINT NOT NULL,
  cita_id BIGINT NOT NULL,
  tipo TEXT NOT NULL,
  inicio BIGINT NOT NULL,
  wamid TEXT,
  estado TEXT NOT NULL DEFAULT 'pendiente',
  detalle TEXT NOT NULL DEFAULT '',
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (negocio_id, cita_id, tipo, inicio)
);
CREATE INDEX IF NOT EXISTS whatsapp_cita_wamid ON whatsapp_cita (wamid) WHERE wamid IS NOT NULL;
CREATE INDEX IF NOT EXISTS whatsapp_cita_inicio ON whatsapp_cita (negocio_id, inicio);
