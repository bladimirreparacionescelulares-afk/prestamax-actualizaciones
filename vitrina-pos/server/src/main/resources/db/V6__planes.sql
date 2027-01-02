-- Planes para elegir al crear la cuenta: descripción y si se ofrecen ahí ("publico").
-- Centro de masajes pasa a ser un plan propio y un módulo que se vende aparte (antes venía en todos los planes).
ALTER TABLE plan ADD COLUMN IF NOT EXISTS descripcion TEXT NOT NULL DEFAULT '';
ALTER TABLE plan ADD COLUMN IF NOT EXISTS publico BOOLEAN NOT NULL DEFAULT TRUE;

UPDATE plan SET descripcion = 'Para empezar: vender, cobrar e imprimir etiquetas en un equipo.' WHERE id = 'esencial' AND descripcion = '';
UPDATE plan SET descripcion = 'Tienda con inventario, cotizaciones y variantes, en varios equipos.' WHERE id = 'negocio' AND descripcion = '';
UPDATE plan SET descripcion = 'Todo: taller, IMEI, facturación electrónica y sucursales sin límite.' WHERE id = 'pro' AND descripcion = '';

INSERT INTO plan (id, nombre, max_equipos, max_usuarios, max_sucursales, orden, descripcion) VALUES
  ('spa', 'Centro de masajes', 3, 6, 1, 4, 'Paquetes de sesiones, agenda, terapeutas, cabinas y comisiones.')
ON CONFLICT (id) DO NOTHING;
INSERT INTO plan_modulo (plan_id, modulo) VALUES
  ('spa', 'ventas'), ('spa', 'etiquetas'), ('spa', 'inventario'), ('spa', 'cotizaciones'), ('spa', 'actividad'), ('spa', 'multiequipo'), ('spa', 'spa')
ON CONFLICT DO NOTHING;

-- Los centros de masajes que ya existen en otros planes conservan el módulo como extra.
INSERT INTO modulo_extra (negocio_id, modulo)
  SELECT n.id, 'spa' FROM negocio n JOIN suscripcion s ON s.negocio_id = n.id
  WHERE n.tipo = 'SPA' AND s.plan_id IN ('esencial', 'negocio', 'pro')
ON CONFLICT DO NOTHING;
DELETE FROM plan_modulo WHERE modulo = 'spa' AND plan_id IN ('esencial', 'negocio', 'pro');
