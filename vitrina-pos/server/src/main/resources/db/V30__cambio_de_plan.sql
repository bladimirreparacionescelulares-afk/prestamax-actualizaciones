-- Cambiar de plan desde la app (y desde "Mi cuenta" en la página).
-- plan_programado: el plan al que BAJA el negocio el día que termina lo que pagó (null = ninguno). La fecha no se guarda:
-- es siempre "pagado hasta" (si paga otra vez su plan de ahora, la bajada se corre al final de lo nuevo pagado).
-- programado_en: cuándo lo pidió (para el registro).
ALTER TABLE suscripcion ADD COLUMN IF NOT EXISTS plan_programado TEXT;
ALTER TABLE suscripcion ADD COLUMN IF NOT EXISTS programado_en TIMESTAMPTZ;
-- En cada pago: el plan al que cambia ('' = pago del mismo plan, como siempre), los días extra que salieron de lo que le
-- quedaba (si alcanzaba para más que el precio) y el descuento por lo que le quedaba del plan de antes (centavos).
ALTER TABLE pago ADD COLUMN IF NOT EXISTS plan_cambio TEXT NOT NULL DEFAULT '';
ALTER TABLE pago ADD COLUMN IF NOT EXISTS dias_extra INT NOT NULL DEFAULT 0;
ALTER TABLE pago ADD COLUMN IF NOT EXISTS credito BIGINT NOT NULL DEFAULT 0;
