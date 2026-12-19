-- Plan Lavadero: se ofrece al crear la cuenta como el Centro de masajes, con el mismo precio (se cambia desde el panel).
INSERT INTO plan (id, nombre, max_equipos, max_usuarios, max_sucursales, orden, descripcion, precio_mensual, precio_anual)
  SELECT 'lavadero', 'Lavadero', 3, 6, 1, 5, 'Turnos, bahías, lavadores, reservas en línea, membresías y pantalla de turnos.',
         COALESCE((SELECT precio_mensual FROM plan WHERE id = 'spa'), 0), COALESCE((SELECT precio_anual FROM plan WHERE id = 'spa'), 0)
ON CONFLICT (id) DO NOTHING;
INSERT INTO plan_modulo (plan_id, modulo) VALUES
  ('lavadero', 'ventas'), ('lavadero', 'etiquetas'), ('lavadero', 'inventario'), ('lavadero', 'cotizaciones'),
  ('lavadero', 'actividad'), ('lavadero', 'multiequipo'), ('lavadero', 'carwash')
ON CONFLICT DO NOTHING;
