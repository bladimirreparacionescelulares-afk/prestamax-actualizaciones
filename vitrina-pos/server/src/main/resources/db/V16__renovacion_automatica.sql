-- Renovación automática del plan (Cobros 2 · Parte A).
-- La tarjeta guardada de cada negocio: SOLO la clave (token) que da el banco o PayPal, cifrada con la llave maestra del servidor,
-- más la marca, los últimos 4 y el vencimiento. El número de la tarjeta nunca llega aquí.
CREATE TABLE IF NOT EXISTS tarjeta_plan (
  negocio_id BIGINT PRIMARY KEY REFERENCES negocio(id),
  proveedor TEXT NOT NULL,                  -- AZUL, PAYPAL o PRACTICE
  token TEXT NOT NULL,                      -- clave del banco cifrada (base64)
  marca TEXT NOT NULL DEFAULT '',
  ultimos4 TEXT NOT NULL DEFAULT '',
  vence TEXT NOT NULL DEFAULT '',           -- AAAAMM ('' = no vence, como PayPal)
  meses INT NOT NULL DEFAULT 1,             -- 1 = se renueva cada mes, 12 = cada año
  activa BOOLEAN NOT NULL DEFAULT true,     -- renovación automática encendida para esta tarjeta
  motivo TEXT NOT NULL DEFAULT '',          -- por qué se apagó (cobros fallidos, tarjeta vencida, el dueño la apagó)
  acepto_texto TEXT NOT NULL,               -- el texto que aceptó el dueño
  acepto_ip TEXT NOT NULL DEFAULT '',
  acepto_fecha TIMESTAMPTZ NOT NULL DEFAULT now(),
  actualizado TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Cada intento de cobro automático. Uno solo por negocio, vencimiento e intento: se anota ANTES de hablar con el banco,
-- así dos revisiones a la vez (o una que se repite) nunca cobran dos veces el mismo período.
CREATE TABLE IF NOT EXISTS cobro_auto (
  id BIGSERIAL PRIMARY KEY,
  negocio_id BIGINT NOT NULL REFERENCES negocio(id),
  hasta BIGINT NOT NULL,                    -- vencimiento que se renueva (milisegundos)
  intento INT NOT NULL,                     -- 1 el día que vence, 2 a los 2 días, 3 a los 4 días
  orden TEXT NOT NULL,                      -- número de orden enviado (Azul: CustomOrderId; PayPal: PayPal-Request-Id)
  pedido TEXT NOT NULL DEFAULT '',          -- pedido de PayPal (para consultarlo)
  pago_id BIGINT,
  proveedor TEXT NOT NULL,
  tarjeta TEXT NOT NULL DEFAULT '',
  monto BIGINT NOT NULL,
  meses INT NOT NULL,
  estado TEXT NOT NULL,                     -- enviando, cobrado, fallo, sin_respuesta, practica
  motivo TEXT NOT NULL DEFAULT '',
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  actualizado TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (negocio_id, hasta, intento)
);
CREATE INDEX IF NOT EXISTS cobro_auto_estado ON cobro_auto(estado);
CREATE INDEX IF NOT EXISTS cobro_auto_negocio ON cobro_auto(negocio_id, creado DESC);

-- Pagos: cuáles fueron automáticos y si el dueño pidió guardar la tarjeta al pagar (con su IP, para el consentimiento).
ALTER TABLE pago ADD COLUMN IF NOT EXISTS automatico BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE pago ADD COLUMN IF NOT EXISTS guardar BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE pago ADD COLUMN IF NOT EXISTS guardar_ip TEXT NOT NULL DEFAULT '';
ALTER TABLE pago ADD COLUMN IF NOT EXISTS guardar_texto TEXT NOT NULL DEFAULT '';
