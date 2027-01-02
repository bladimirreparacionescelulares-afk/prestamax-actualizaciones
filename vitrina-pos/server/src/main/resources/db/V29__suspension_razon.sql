-- Negocio suspendido: por qué (panel → Suspender). 'pago' = por falta de pago: el dueño paga desde la app (Mi plan → Pagar y
-- reactivar) y el negocio se reactiva solo al aprobarse el pago. 'otra' = otra razón: no puede pagar para reactivarlo, solo
-- Vitrina POS lo reactiva desde el panel. Vacío si no está suspendido. suspendido_desde: cuándo se suspendió (null si no se sabe).
-- Los que ya estaban suspendidos quedan como 'otra' (nada cambia para ellos), con la fecha de su última suspensión en el panel.
ALTER TABLE negocio ADD COLUMN IF NOT EXISTS suspendido_razon TEXT NOT NULL DEFAULT '';
ALTER TABLE negocio ADD COLUMN IF NOT EXISTS suspendido_desde TIMESTAMPTZ;
UPDATE negocio SET suspendido_razon = 'otra' WHERE suspendido AND suspendido_razon = '';
UPDATE negocio n SET suspendido_desde = (SELECT max(a.creado) FROM admin_actividad a WHERE a.accion = 'Suspendió' AND a.detalle = 'negocio ' || n.id)
  WHERE suspendido AND suspendido_desde IS NULL;
