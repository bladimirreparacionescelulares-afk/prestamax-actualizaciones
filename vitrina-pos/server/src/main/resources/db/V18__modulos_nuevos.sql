-- 1.87: siete partes que antes traían todos los planes pasan a ser módulos que separan los planes.
--   escanear (Escanear y crear y plantillas de productos), bancos (Caja y bancos; la caja sigue en ventas),
--   areas (Áreas del negocio), cobrarcaja (Vender y cobrar en caja), bascula (Báscula conectada),
--   ponchador (Ponchador en la entrada) y rrhh (Recursos Humanos y nómina).
-- Solo se agregan módulos a los planes: no se quita ninguno de los que ya tienen.
-- Los negocios que ya usan una parte que su plan no trae la conservan como módulo extra sin costo: eso lo hace el
-- servidor al arrancar (mira los datos de cada negocio, que no están en esta base) y lo anota en el registro.

-- Generales: Esencial = ventas, inventario, cotizaciones, etiquetas y escanear; Negocio = Esencial + bancos, áreas,
-- cobrar en caja, báscula y ponchador; Pro = todo, con Recursos Humanos.
-- Farmacia, Lavadero y Masajes, por escalón: el básico trae escanear; el del medio, escanear, bancos, áreas, cobrar en
-- caja, báscula y ponchador; el Pro, todo con Recursos Humanos.
INSERT INTO plan_modulo (plan_id, modulo)
SELECT x.plan_id, x.modulo FROM (VALUES
  ('esencial', 'ventas'), ('esencial', 'inventario'), ('esencial', 'cotizaciones'), ('esencial', 'etiquetas'), ('esencial', 'escanear'),
  ('negocio', 'ventas'), ('negocio', 'inventario'), ('negocio', 'cotizaciones'), ('negocio', 'etiquetas'), ('negocio', 'escanear'),
  ('negocio', 'bancos'), ('negocio', 'areas'), ('negocio', 'cobrarcaja'), ('negocio', 'bascula'), ('negocio', 'ponchador'),
  ('farmacia-basica', 'escanear'), ('masajes-basico', 'escanear'), ('lavadero-basico', 'escanear'),
  ('farmacia', 'escanear'), ('farmacia', 'bancos'), ('farmacia', 'areas'), ('farmacia', 'cobrarcaja'), ('farmacia', 'bascula'), ('farmacia', 'ponchador'),
  ('spa', 'escanear'), ('spa', 'bancos'), ('spa', 'areas'), ('spa', 'cobrarcaja'), ('spa', 'bascula'), ('spa', 'ponchador'),
  ('lavadero', 'escanear'), ('lavadero', 'bancos'), ('lavadero', 'areas'), ('lavadero', 'cobrarcaja'), ('lavadero', 'bascula'), ('lavadero', 'ponchador')
) AS x(plan_id, modulo)
JOIN plan p ON p.id = x.plan_id
ON CONFLICT DO NOTHING;

-- Los Pro de cada tipo: los siete.
INSERT INTO plan_modulo (plan_id, modulo)
SELECT p.id, m.modulo FROM plan p
CROSS JOIN (VALUES ('escanear'), ('bancos'), ('areas'), ('cobrarcaja'), ('bascula'), ('ponchador'), ('rrhh')) AS m(modulo)
WHERE p.id IN ('pro', 'farmacia-pro', 'masajes-pro', 'lavadero-pro')
ON CONFLICT DO NOTHING;

-- Los planes hechos a mano en el panel (no son de los de arriba) traían todo esto sin saberlo: lo conservan.
-- El dueño los ajusta en el panel → Planes.
INSERT INTO plan_modulo (plan_id, modulo)
SELECT p.id, m.modulo FROM plan p
CROSS JOIN (VALUES ('escanear'), ('bancos'), ('areas'), ('cobrarcaja'), ('bascula'), ('ponchador'), ('rrhh')) AS m(modulo)
WHERE p.id NOT IN ('esencial', 'negocio', 'pro', 'farmacia-basica', 'farmacia', 'farmacia-pro',
                   'masajes-basico', 'spa', 'masajes-pro', 'lavadero-basico', 'lavadero', 'lavadero-pro')
ON CONFLICT DO NOTHING;

-- Lo que dice cada plan general al crear la cuenta (solo si el dueño no lo cambió en el panel).
UPDATE plan SET descripcion = 'Para empezar: vender, inventario, cotizaciones, etiquetas y escanear para crear productos, en un equipo.'
  WHERE id = 'esencial' AND descripcion = 'Para empezar: vender, cobrar e imprimir etiquetas en un equipo.';
UPDATE plan SET descripcion = 'Tienda con facturación electrónica, caja y bancos, áreas, cobrar en caja, báscula y ponchador, en varios equipos.'
  WHERE id = 'negocio' AND descripcion = 'Tienda con inventario, facturación electrónica y varios equipos.';
UPDATE plan SET descripcion = 'Todo, con Recursos Humanos y nómina: taller, IMEI, facturación electrónica y sucursales sin límite.'
  WHERE id = 'pro' AND descripcion = 'Todo: taller, IMEI, facturación electrónica y sucursales sin límite.';
