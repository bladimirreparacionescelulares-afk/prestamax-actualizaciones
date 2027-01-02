-- Cobro del servicio (2.8): pagos (tarjeta con Azul, PayPal o transferencia con comprobante) y avisos de vencimiento.
CREATE TABLE IF NOT EXISTS pago (
  id BIGSERIAL PRIMARY KEY,
  negocio_id BIGINT NOT NULL REFERENCES negocio(id),
  plan_id TEXT NOT NULL,
  meses INT NOT NULL,
  monto BIGINT NOT NULL,                -- centavos de RD$
  metodo TEXT NOT NULL,                 -- transferencia, azul, paypal, manual
  referencia TEXT NOT NULL DEFAULT '',
  estado TEXT NOT NULL DEFAULT 'pendiente', -- pendiente, aprobado, rechazado
  comprobante TEXT NOT NULL DEFAULT '',  -- archivo de la foto (transferencia)
  nota TEXT NOT NULL DEFAULT '',
  hasta TIMESTAMPTZ,                     -- hasta cuándo quedó pagado al aprobarse
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  resuelto TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS pago_negocio ON pago(negocio_id, creado DESC);
CREATE INDEX IF NOT EXISTS pago_estado ON pago(estado, creado DESC);

-- Avisos de vencimiento ya enviados (uno por negocio, fecha de vencimiento y días antes).
CREATE TABLE IF NOT EXISTS aviso_cobro (
  negocio_id BIGINT NOT NULL,
  hasta BIGINT NOT NULL,
  dias INT NOT NULL,
  enviado TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (negocio_id, hasta, dias)
);

-- Precios de lanzamiento (ITBIS incluido), solo si todavía no se pusieron desde el panel.
-- Anual = 10 meses (2 meses gratis). Comparados con otros POS del país (RD$ 900–4,500 al mes).
UPDATE plan SET precio_mensual = 99000, precio_anual = 990000 WHERE id = 'esencial' AND precio_mensual = 0;
UPDATE plan SET precio_mensual = 189000, precio_anual = 1890000 WHERE id = 'negocio' AND precio_mensual = 0;
UPDATE plan SET precio_mensual = 349000, precio_anual = 3490000 WHERE id = 'pro' AND precio_mensual = 0;
UPDATE plan SET precio_mensual = 199000, precio_anual = 1990000 WHERE id = 'spa' AND precio_mensual = 0;
-- La facturación electrónica se vuelve obligatoria para todos: el plan Negocio la incluye (como los competidores).
INSERT INTO plan_modulo (plan_id, modulo) VALUES ('negocio', 'facturacion') ON CONFLICT DO NOTHING;
UPDATE plan SET descripcion = 'Tienda con inventario, facturación electrónica y varios equipos.'
  WHERE id = 'negocio' AND descripcion = 'Tienda con inventario, cotizaciones y variantes, en varios equipos.';
