-- Correos que no salieron (incidente del 11/12: los correos ya no se mandan dentro del pedido; salen en una fila aparte).
-- Si Resend no contesta después de unos intentos, o el servidor se apaga con correos en la fila, el correo queda aquí y la
-- fila lo vuelve a intentar sola (cada vez con más espera, hasta 48 horas desde que se pidió).
-- datos: para, asunto y texto CIFRADOS con la llave maestra (un correo puede traer un código para entrar o cambiar la
-- contraseña): aquí no se lee nada sin la llave. intentos: cuántas veces se intentó desde esta tabla. proximo: cuándo le
-- toca otra vez (mientras uno lo está enviando, se corre 10 minutos para que otro no lo tome). error: lo último que pasó.
CREATE TABLE IF NOT EXISTS correo_pendiente (
  id BIGSERIAL PRIMARY KEY,
  datos TEXT NOT NULL,
  intentos INT NOT NULL DEFAULT 0,
  proximo TIMESTAMPTZ NOT NULL DEFAULT now(),
  creado TIMESTAMPTZ NOT NULL DEFAULT now(),
  error TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS correo_pendiente_proximo ON correo_pendiente (proximo);
