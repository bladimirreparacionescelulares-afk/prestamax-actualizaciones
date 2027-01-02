-- Planes con los mismos tres escalones en todos los tipos: Esencial · Negocio · Pro (maqueta de precios aprobada).
-- En el panel y los recibos van con su tipo ("Farmacia Esencial"); la página, Mi cuenta y la app muestran el nombre corto.
-- Solo se cambia el nombre que no se tocó en el panel.
UPDATE plan SET nombre = 'Farmacia Esencial' WHERE id = 'farmacia-basica' AND nombre = 'Farmacia Básica';
UPDATE plan SET nombre = 'Farmacia Negocio' WHERE id = 'farmacia' AND nombre = 'Farmacia';
UPDATE plan SET nombre = 'Masajes Esencial' WHERE id = 'masajes-basico' AND nombre = 'Masajes Básico';
UPDATE plan SET nombre = 'Masajes Negocio' WHERE id = 'spa' AND nombre = 'Masajes';
UPDATE plan SET nombre = 'Lavadero Esencial' WHERE id = 'lavadero-basico' AND nombre = 'Lavadero Básico';
UPDATE plan SET nombre = 'Lavadero Negocio' WHERE id = 'lavadero' AND nombre = 'Lavadero';
