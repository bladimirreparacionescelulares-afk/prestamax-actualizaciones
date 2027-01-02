-- Reservas en línea: el enlace público de cada negocio (reservas.facturaprord.online/<enlace>).
CREATE TABLE reserva_enlace (
  slug TEXT PRIMARY KEY,
  negocio_id BIGINT NOT NULL UNIQUE REFERENCES negocio(id) ON DELETE CASCADE,
  actualizado TIMESTAMPTZ NOT NULL DEFAULT now()
);
