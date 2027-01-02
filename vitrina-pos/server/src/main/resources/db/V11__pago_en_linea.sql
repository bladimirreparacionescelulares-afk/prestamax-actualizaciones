-- Pago del plan en línea (tarjeta con Azul o CardNET, y PayPal en dólares).
-- estado 'en_linea': el cliente fue al banco y todavía no vuelve; 'cancelado': no se completó.
ALTER TABLE pago ADD COLUMN IF NOT EXISTS orden TEXT NOT NULL DEFAULT '';
ALTER TABLE pago ADD COLUMN IF NOT EXISTS tarjeta TEXT NOT NULL DEFAULT '';
ALTER TABLE pago ADD COLUMN IF NOT EXISTS monto_usd BIGINT NOT NULL DEFAULT 0;   -- centavos de US$ (PayPal)
ALTER TABLE pago ADD COLUMN IF NOT EXISTS sesion TEXT NOT NULL DEFAULT '';       -- sesión de CardNET o pedido de PayPal
CREATE INDEX IF NOT EXISTS pago_orden ON pago(orden);
