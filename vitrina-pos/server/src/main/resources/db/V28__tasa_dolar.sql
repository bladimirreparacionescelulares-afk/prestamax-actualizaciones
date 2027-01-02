-- Tasa del dólar automática: la tasa leída cada día (una por día y por fuente: bc = Banco Central · venta, mercado = otra
-- fuente de mercado). Sirve para la lista de los últimos días del panel y para calcular la de cada negocio con la misma
-- lectura. tasa: centavos de RD$ por US$1, sin el margen. leida: cuándo se leyó.
CREATE TABLE IF NOT EXISTS tasa_dolar (
  dia DATE NOT NULL,
  fuente TEXT NOT NULL,
  tasa BIGINT NOT NULL,
  leida TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (dia, fuente)
);
