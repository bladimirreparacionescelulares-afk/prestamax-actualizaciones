-- Versión mínima obligatoria: una sola fila con la versión que se pide, desde cuándo se deja de cobrar y un mensaje.
CREATE TABLE IF NOT EXISTS version_minima (
  id INT PRIMARY KEY DEFAULT 1 CHECK (id = 1),
  version TEXT,
  desde TIMESTAMPTZ,
  mensaje TEXT NOT NULL DEFAULT '',
  actualizado TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO version_minima (id) VALUES (1) ON CONFLICT DO NOTHING;

-- La versión de la app de cada equipo (la manda en cada llamada; se anota al pedir su ficha).
ALTER TABLE equipo ADD COLUMN IF NOT EXISTS version TEXT NOT NULL DEFAULT '';
