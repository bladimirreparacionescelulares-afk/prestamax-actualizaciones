-- Reservas en línea separadas por módulo: un negocio puede tener varios enlaces (el suyo de siempre, el de la página del
-- lavadero y el de la de masajes). tipo: '' = el enlace del negocio (Vitrina Pedidos, catálogo, TV), 'WASH' o 'SPA' = el
-- de esa página cuando es distinto. El enlace sigue siendo único entre todos los negocios.
ALTER TABLE reserva_enlace DROP CONSTRAINT IF EXISTS reserva_enlace_negocio_id_key;
ALTER TABLE reserva_enlace ADD COLUMN IF NOT EXISTS tipo TEXT NOT NULL DEFAULT '';
CREATE UNIQUE INDEX IF NOT EXISTS reserva_enlace_negocio_tipo ON reserva_enlace(negocio_id, tipo);
