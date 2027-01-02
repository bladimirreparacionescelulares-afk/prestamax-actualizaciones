-- Catálogo en línea: "Cómo le va a tu catálogo". Solo cuentas por día (nunca quién visitó, su IP ni nada de la persona).
-- Una visita por persona al día (lo cuenta su navegador), los toques a WhatsApp, los que fueron a pedir y las fichas abiertas.
-- Se guardan unos 90 días: lo de antes se borra solo.
CREATE TABLE IF NOT EXISTS catalogo_dia (
  negocio_id BIGINT NOT NULL,
  dia DATE NOT NULL,
  visitas INT NOT NULL DEFAULT 0,
  whatsapp INT NOT NULL DEFAULT 0,
  pedir INT NOT NULL DEFAULT 0,
  vistas INT NOT NULL DEFAULT 0,
  PRIMARY KEY (negocio_id, dia)
);
-- Cuántas veces se abrió la ficha de cada producto cada día ("Lo más visto").
CREATE TABLE IF NOT EXISTS catalogo_vista (
  negocio_id BIGINT NOT NULL,
  dia DATE NOT NULL,
  producto_id BIGINT NOT NULL,
  n INT NOT NULL DEFAULT 0,
  PRIMARY KEY (negocio_id, dia, producto_id)
);
CREATE INDEX IF NOT EXISTS catalogo_dia_viejo ON catalogo_dia (dia);
CREATE INDEX IF NOT EXISTS catalogo_vista_viejo ON catalogo_vista (dia);
