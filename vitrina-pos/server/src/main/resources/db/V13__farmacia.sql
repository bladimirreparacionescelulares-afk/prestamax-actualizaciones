-- Plan Farmacia: medicamentos (lotes, vencimientos, controlados, pedido sugerido) y seguros (ARS) pasan a ser módulos que se venden.
-- Va después de Centro de masajes y antes de Lavadero. Arranca con el precio del plan Centro de masajes (se cambia desde el panel).
INSERT INTO plan (id, nombre, max_equipos, max_usuarios, max_sucursales, orden, descripcion, precio_mensual, precio_anual)
  SELECT 'farmacia', 'Farmacia', 3, 6, 1, 5, 'Ventas con seguro (ARS), lotes y vencimientos, libro de controlados y pedido sugerido.',
         COALESCE((SELECT precio_mensual FROM plan WHERE id = 'spa'), 0), COALESCE((SELECT precio_anual FROM plan WHERE id = 'spa'), 0)
ON CONFLICT (id) DO NOTHING;
UPDATE plan SET orden = 6 WHERE id = 'lavadero' AND orden = 5;
INSERT INTO plan_modulo (plan_id, modulo) VALUES
  ('farmacia', 'ventas'), ('farmacia', 'etiquetas'), ('farmacia', 'inventario'), ('farmacia', 'cotizaciones'), ('farmacia', 'facturacion'),
  ('farmacia', 'actividad'), ('farmacia', 'multiequipo'), ('farmacia', 'farmacia'), ('farmacia', 'seguros')
ON CONFLICT DO NOTHING;

-- Las farmacias que ya existen en otros planes conservan lo que usaban, sin costo, hasta que se les cambie el plan.
INSERT INTO modulo_extra (negocio_id, modulo, precio_mensual)
  SELECT n.id, m.modulo, 0 FROM negocio n JOIN suscripcion s ON s.negocio_id = n.id
  CROSS JOIN (VALUES ('farmacia'), ('seguros')) AS m(modulo)
  WHERE n.tipo = 'PHARMACY' AND s.plan_id <> 'farmacia'
ON CONFLICT DO NOTHING;
