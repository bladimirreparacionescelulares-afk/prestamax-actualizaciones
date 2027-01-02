-- Temporadas: diseños de fechas especiales (Navidad, Día de las Madres…) que el dueño de Vitrina POS programa en el panel.
-- Cada una se pone sola el día de inicio y se quita sola al terminar el día de fin (hora de RD, el último día incluido).
-- No se permiten dos con fechas que se cruzan (lo revisa el servidor al guardar).
CREATE TABLE IF NOT EXISTS temporada (
  id BIGSERIAL PRIMARY KEY,
  plantilla TEXT NOT NULL,                      -- "navidad", "madres"… o "mia" (la propia)
  color1 TEXT NOT NULL DEFAULT '',              -- la propia: "#RRGGBB"
  color2 TEXT NOT NULL DEFAULT '',
  adorno TEXT NOT NULL DEFAULT '',              -- la propia: un emoji para la esquina
  imagen BYTEA,                                 -- la propia: una imagen PNG para la esquina (300 KB como mucho)
  imagen_huella TEXT NOT NULL DEFAULT '',
  nombre TEXT NOT NULL DEFAULT '',              -- la propia: cómo se llama ("Aniversario")
  mensaje TEXT NOT NULL DEFAULT '',             -- corto (60 letras)
  desde DATE NOT NULL,
  hasta DATE NOT NULL,                          -- incluido: se quita a las 11:59 p. m. de ese día
  en_pos BOOLEAN NOT NULL DEFAULT TRUE,         -- la caja de Vitrina POS (el carrito)
  en_pedidos BOOLEAN NOT NULL DEFAULT TRUE,     -- Vitrina Pedidos
  quitada BOOLEAN NOT NULL DEFAULT FALSE,       -- "Quitar ya" o borrada: ya no sale en ninguna parte
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  actualizado TIMESTAMPTZ NOT NULL DEFAULT now(),
  CHECK (hasta >= desde)
);
CREATE INDEX IF NOT EXISTS temporada_fechas ON temporada (hasta) WHERE NOT quitada;
