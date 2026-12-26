-- Planes por tipo de negocio: cada farmacia, lavadero o centro de masajes ve al registrarse solo los 3 planes de su tipo.
ALTER TABLE plan ADD COLUMN IF NOT EXISTS tipo TEXT NOT NULL DEFAULT 'GENERAL';
ALTER TABLE plan ADD COLUMN IF NOT EXISTS recomendado BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE plan SET recomendado = TRUE WHERE id = 'negocio';
UPDATE plan SET tipo = 'PHARMACY', recomendado = TRUE, orden = 11 WHERE id = 'farmacia';
UPDATE plan SET tipo = 'SPA', recomendado = TRUE, orden = 21, nombre = 'Masajes' WHERE id = 'spa' AND nombre = 'Centro de masajes';
UPDATE plan SET tipo = 'SPA', recomendado = TRUE, orden = 21 WHERE id = 'spa';
UPDATE plan SET tipo = 'CARWASH', recomendado = TRUE, orden = 31 WHERE id = 'lavadero';

-- Partes que ahora separan los planes: pedido sugerido, reservas en línea, membresías, pantalla de turnos y comisiones.
-- Los planes del medio las traen, para que nadie pierda nada.
INSERT INTO plan_modulo (plan_id, modulo) VALUES
  ('farmacia', 'pedido'),
  ('spa', 'reservas'), ('spa', 'membresias'), ('spa', 'comisiones'),
  ('lavadero', 'reservas'), ('lavadero', 'membresias'), ('lavadero', 'pantalla')
ON CONFLICT DO NOTHING;

-- Quien compró farmacia, masajes o lavadero como extra en un plan general conserva también sus partes.
INSERT INTO modulo_extra (negocio_id, modulo, precio_mensual)
  SELECT e.negocio_id, x.m, 0 FROM modulo_extra e
  JOIN (VALUES ('farmacia', 'pedido'), ('spa', 'reservas'), ('spa', 'membresias'), ('spa', 'comisiones'),
               ('carwash', 'reservas'), ('carwash', 'membresias'), ('carwash', 'pantalla')) AS x(base, m) ON x.base = e.modulo
  WHERE e.hasta IS NULL OR e.hasta > now()
ON CONFLICT DO NOTHING;

-- Facturación electrónica y actividad pasan al plan Pro de cada tipo: quien ya está en el del medio las conserva como extra.
INSERT INTO modulo_extra (negocio_id, modulo, precio_mensual)
  SELECT s.negocio_id, m.modulo, 0 FROM suscripcion s JOIN plan_modulo m ON m.plan_id = s.plan_id
  WHERE s.plan_id IN ('farmacia', 'spa', 'lavadero') AND m.modulo IN ('facturacion', 'actividad')
ON CONFLICT DO NOTHING;
DELETE FROM plan_modulo WHERE plan_id IN ('farmacia', 'spa', 'lavadero') AND modulo IN ('facturacion', 'actividad');

-- Los planes Básico y Pro de cada tipo (precios de ejemplo: se cambian desde el panel).
INSERT INTO plan (id, nombre, max_equipos, max_usuarios, max_sucursales, orden, descripcion, precio_mensual, precio_anual, tipo) VALUES
  ('farmacia-basica', 'Farmacia Básica', 1, 2, 1, 10, 'Para empezar en un solo equipo: lotes, vencimientos y libro de controlados.', 120000, 1200000, 'PHARMACY'),
  ('farmacia-pro', 'Farmacia Pro', 99, 0, 0, 12, 'Sucursales y facturación electrónica, sin límite de equipos.', 320000, 3200000, 'PHARMACY'),
  ('masajes-basico', 'Masajes Básico', 1, 2, 1, 20, 'Agenda, paquetes de sesiones y terapeutas en un equipo.', 100000, 1000000, 'SPA'),
  ('masajes-pro', 'Masajes Pro', 99, 0, 0, 22, 'Sucursales y facturación electrónica, sin límite de equipos.', 290000, 2900000, 'SPA'),
  ('lavadero-basico', 'Lavadero Básico', 1, 2, 1, 30, 'Turnos con ticket, lavadores y caja en un equipo.', 100000, 1000000, 'CARWASH'),
  ('lavadero-pro', 'Lavadero Pro', 99, 0, 0, 32, 'Sucursales y facturación electrónica, sin límite de equipos.', 290000, 2900000, 'CARWASH')
ON CONFLICT (id) DO NOTHING;
INSERT INTO plan_modulo (plan_id, modulo) VALUES
  ('farmacia-basica', 'ventas'), ('farmacia-basica', 'etiquetas'), ('farmacia-basica', 'inventario'), ('farmacia-basica', 'farmacia'),
  ('farmacia-pro', 'ventas'), ('farmacia-pro', 'etiquetas'), ('farmacia-pro', 'inventario'), ('farmacia-pro', 'cotizaciones'), ('farmacia-pro', 'multiequipo'),
  ('farmacia-pro', 'farmacia'), ('farmacia-pro', 'seguros'), ('farmacia-pro', 'pedido'), ('farmacia-pro', 'facturacion'), ('farmacia-pro', 'actividad'),
  ('masajes-basico', 'ventas'), ('masajes-basico', 'etiquetas'), ('masajes-basico', 'inventario'), ('masajes-basico', 'spa'),
  ('masajes-pro', 'ventas'), ('masajes-pro', 'etiquetas'), ('masajes-pro', 'inventario'), ('masajes-pro', 'cotizaciones'), ('masajes-pro', 'multiequipo'),
  ('masajes-pro', 'spa'), ('masajes-pro', 'reservas'), ('masajes-pro', 'membresias'), ('masajes-pro', 'comisiones'), ('masajes-pro', 'facturacion'), ('masajes-pro', 'actividad'),
  ('lavadero-basico', 'ventas'), ('lavadero-basico', 'etiquetas'), ('lavadero-basico', 'inventario'), ('lavadero-basico', 'carwash'),
  ('lavadero-pro', 'ventas'), ('lavadero-pro', 'etiquetas'), ('lavadero-pro', 'inventario'), ('lavadero-pro', 'cotizaciones'), ('lavadero-pro', 'multiequipo'),
  ('lavadero-pro', 'carwash'), ('lavadero-pro', 'reservas'), ('lavadero-pro', 'membresias'), ('lavadero-pro', 'pantalla'), ('lavadero-pro', 'facturacion'), ('lavadero-pro', 'actividad')
ON CONFLICT DO NOTHING;
