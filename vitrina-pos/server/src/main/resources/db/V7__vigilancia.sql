-- Vigilancia (2.7g): ajustes del dueño de Vitrina POS, avisos enviados, errores de la app y cuota de fotos por plan.
CREATE TABLE IF NOT EXISTS ajuste (
  clave TEXT PRIMARY KEY,
  valor TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS alerta (
  id BIGSERIAL PRIMARY KEY,
  tipo TEXT NOT NULL,
  titulo TEXT NOT NULL,
  detalle TEXT NOT NULL DEFAULT '',
  creada TIMESTAMPTZ NOT NULL DEFAULT now(),
  resuelta TIMESTAMPTZ,
  enviada BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX IF NOT EXISTS alerta_creada ON alerta(creada DESC);

-- Cada vez que la app se cerró por un error; los iguales comparten huella.
CREATE TABLE IF NOT EXISTS error_app (
  id BIGSERIAL PRIMARY KEY,
  huella TEXT NOT NULL,
  negocio_id BIGINT,
  equipo_id TEXT NOT NULL DEFAULT '',
  tipo TEXT NOT NULL,
  donde TEXT NOT NULL DEFAULT '',
  pantalla TEXT NOT NULL DEFAULT '',
  detalle TEXT NOT NULL DEFAULT '',
  version TEXT NOT NULL DEFAULT '',
  plataforma TEXT NOT NULL DEFAULT '',
  modelo TEXT NOT NULL DEFAULT '',
  ocurrio TIMESTAMPTZ NOT NULL,
  recibido TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS error_app_huella ON error_app(huella, ocurrio DESC);
CREATE INDEX IF NOT EXISTS error_app_ocurrio ON error_app(ocurrio DESC);

-- Errores marcados como resueltos (vuelven a la lista si pasan otra vez después).
CREATE TABLE IF NOT EXISTS error_resuelto (
  huella TEXT PRIMARY KEY,
  resuelto TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE plan ADD COLUMN IF NOT EXISTS max_fotos_mb INT NOT NULL DEFAULT 500;
UPDATE plan SET max_fotos_mb = 200 WHERE id = 'esencial';
UPDATE plan SET max_fotos_mb = 2000 WHERE id = 'pro';
