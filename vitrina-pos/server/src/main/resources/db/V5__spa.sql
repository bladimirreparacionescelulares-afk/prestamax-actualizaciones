-- Módulo Centro de masajes (paquetes de sesiones): disponible en todos los planes; el dueño lo cambia desde el panel.
INSERT INTO plan_modulo (plan_id, modulo) VALUES ('esencial', 'spa'), ('negocio', 'spa'), ('pro', 'spa') ON CONFLICT DO NOTHING;
