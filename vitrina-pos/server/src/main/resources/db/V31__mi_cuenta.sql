-- Mi cuenta en la página de Vitrina (V31).
-- "Datos para mis facturas": nombre o razón social y RNC (o cédula) que salen en los recibos de Vitrina POS de cada negocio.
ALTER TABLE negocio ADD COLUMN IF NOT EXISTS factura_nombre TEXT NOT NULL DEFAULT '';
ALTER TABLE negocio ADD COLUMN IF NOT EXISTS factura_rnc TEXT NOT NULL DEFAULT '';
-- "Cerrar Mi cuenta en todos los navegadores": sube en uno y las sesiones web de antes de esa cuenta dejan de valer.
ALTER TABLE cuenta ADD COLUMN IF NOT EXISTS web_sesion INT NOT NULL DEFAULT 0;
