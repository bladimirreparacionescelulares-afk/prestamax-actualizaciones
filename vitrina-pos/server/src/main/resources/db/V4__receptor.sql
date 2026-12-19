-- 2.4b: cada RNC que recibe facturas electrónicas en la nube apunta a un solo negocio.
CREATE TABLE receptor (
  rnc TEXT PRIMARY KEY,
  negocio_id BIGINT NOT NULL REFERENCES negocio(id) ON DELETE CASCADE,
  actualizado TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX receptor_negocio ON receptor(negocio_id);
